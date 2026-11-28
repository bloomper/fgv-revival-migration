package nu.fgv.revival.migration;

import nu.fgv.revival.migration.Proposal.Chapter;
import nu.fgv.revival.migration.Proposal.Item;
import nu.fgv.revival.migration.Proposal.Paragraph;
import nu.fgv.revival.migration.Proposal.Section;
import nu.fgv.revival.migration.Proposal.Text;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Checks the proposal, and builds Nyuppsättning's first guide draft from it through the GraphQL API that the web's
 * editor uses. The draft is left for a super admin to read, translate and publish.
 */
@Component
public class Applier {

    private static final Logger log = LoggerFactory.getLogger(Applier.class);

    /** {@code GuideRules} in fgv-revival-server. */
    static final int MAX_TITLE = 255;
    static final int MAX_ITEM_TEXT = 5_000;
    static final int MAX_INTRODUCTION = 20_000;

    private static final String STATE = """
            query {
              guideVersions { id label }
              guideDraft { draft { id version chapters { id } } }
              guideItemTypes { id }
            }""";
    private static final String START = "mutation { guideDraftStart { draft { id version } } }";
    private static final String INTRODUCTION = """
            mutation($input: GuideIntroductionInput!) { guideIntroductionUpdate(input: $input) { id version } }""";
    private static final String CHAPTER = """
            mutation($input: GuideChapterCreateInput!) { guideChapterCreate(input: $input) { id } }""";
    private static final String SECTION = """
            mutation($input: GuideSectionCreateInput!) { guideSectionCreate(input: $input) { id } }""";
    private static final String ITEM = """
            mutation($input: GuideItemCreateInput!) { guideItemCreate(input: $input) { id } }""";
    private static final String DISCARD = "mutation($id: ID!, $version: Int!) { guideDraftDiscard(id: $id, version: $version) }";

    private final MigrationProperties properties;
    private final JsonMapper jsonMapper;
    private final RevivalApi api;

    public Applier(final MigrationProperties properties, final JsonMapper jsonMapper, final RevivalApi api) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.api = api;
    }

    /** {@code propose}: reads the Word document and writes the proposal, unless one is there already. */
    public void propose(final @Nullable Path docx, final boolean overwrite) throws IOException {
        final Path target = properties.proposal();

        if (Files.exists(target) && !overwrite) {
            throw new IllegalStateException(target + " exists and may hold corrections; propose --force to replace it");
        }

        final Proposal proposal = GuideDocxParser.parse(docx == null ? properties.docx() : docx);

        Files.createDirectories(target.getParent());
        jsonMapper.writerWithDefaultPrettyPrinter().writeValue(target.toFile(), proposal);
        log.info("Wrote {}: {}", target, summary(proposal));
        proposal._warnings().forEach(warning -> log.info("  {} in {} / {}{}", warning.code(), warning.chapter(), warning.section(),
                warning.detail() == null ? "" : ": " + warning.detail()));
    }

    /** {@code try} and {@code apply}. */
    public void apply(final boolean dryRun) throws IOException {
        final Proposal proposal = read();
        final List<String> problems = new ArrayList<>(problems(proposal));
        final JsonNode state = api.graphql(STATE, Map.of());
        final Set<String> types = new TreeSet<>();

        state.path("guideItemTypes").forEach(type -> types.add(type.path("id").asString()));
        if (!state.path("guideVersions").isEmpty()) {
            problems.add("Nyuppsättning already has a published guide; later versions are edited in the application");
        }
        if (!state.path("guideDraft").isNull() && !state.path("guideDraft").isMissingNode()) {
            problems.add("Nyuppsättning already has a draft (" + state.path("guideDraft").path("draft").path("chapters").size()
                    + " chapters); publish or discard it first (discard --confirm removes it)");
        }
        typesUsed(proposal).stream()
                .filter(type -> !types.contains(type))
                .forEach(type -> problems.add("Nyuppsättning has no item type " + type + " (it has " + String.join(", ", types) + ")"));

        final Map<String, Object> result = new LinkedHashMap<>();

        result.put("at", Instant.now().toString());
        result.put("dryRun", dryRun);
        result.put("counts", counts(proposal));
        result.put("problems", problems);
        if (!problems.isEmpty()) {
            save(dryRun, result);
            throw new IllegalStateException("Not applied:\n  " + String.join("\n  ", problems));
        }
        if (dryRun) {
            save(true, result);
            log.info("Would build the draft: {}", summary(proposal));
            return;
        }
        result.put("draftId", build(proposal));
        save(false, result);
        log.info("Built the draft {}: {}. Read it in Nyuppsättning, add the English text, and publish it (it becomes v1; its note can name Word v5).", result.get("draftId"), summary(proposal));
    }

    /** {@code discard --confirm}: removes the draft, e.g. one that an apply left half built. */
    public void discard() {
        final JsonNode draft = api.graphql(STATE, Map.of()).path("guideDraft").path("draft");

        if (draft.isMissingNode() || draft.isNull()) {
            log.info("There is no draft");
            return;
        }
        api.graphql(DISCARD, Map.of("id", draft.path("id").asString(), "version", draft.path("version").asInt()));
        log.info("Discarded the draft {}", draft.path("id").asString());
    }

    private String build(final Proposal proposal) {
        final JsonNode draft = api.graphql(START, Map.of()).path("guideDraftStart").path("draft");
        final String draftId = draft.path("id").asString();

        try {
            final String introduction = introduction(proposal, Paragraph::sv);

            if (!introduction.isEmpty()) {
                api.graphql(INTRODUCTION, Map.of("input", Map.of(
                        "versionId", draftId,
                        "version", draft.path("version").asInt(),
                        "introduction", localized(new Text(introduction, emptyToNull(introduction(proposal, Paragraph::en)))))));
            }
            for (final Chapter chapter : proposal.chapters()) {
                final String chapterId = create(CHAPTER, "guideChapterCreate", Map.of("versionId", draftId, "title", localized(chapter.title())));

                items(chapterId, null, chapter.items());
                for (final Section section : chapter.sections()) {
                    if (!section.skipped()) {
                        items(chapterId, create(SECTION, "guideSectionCreate", Map.of("chapterId", chapterId, "title", localized(section.title()))),
                                section.items());
                    }
                }
                log.info("  {}", chapter.title().sv());
            }
        } catch (final RuntimeException e) {
            throw new IllegalStateException("The draft " + draftId + " is half built. Run discard --confirm, correct the proposal and apply again", e);
        }
        return draftId;
    }

    private void items(final String chapterId, final @Nullable String sectionId, final List<Item> items) {
        for (final Item item : items) {
            if (item.skipped()) {
                continue;
            }

            final Map<String, Object> input = new HashMap<>();

            input.put("chapterId", chapterId);
            input.put("sectionId", sectionId);
            input.put("type", item.type());
            input.put("text", localized(item.text()));
            create(ITEM, "guideItemCreate", input);
        }
    }

    private String create(final String mutation, final String field, final Map<String, Object> input) {
        return api.graphql(mutation, Map.of("input", input)).path(field).path("id").asString();
    }

    private static Map<String, Object> localized(final Text text) {
        final Map<String, Object> localized = new HashMap<>();

        localized.put("sv", text.sv().strip());
        localized.put("en", emptyToNull(text.en()));
        return localized;
    }

    private static @Nullable String emptyToNull(final @Nullable String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static String introduction(final Proposal proposal, final Function<Paragraph, @Nullable String> language) {
        return proposal.introduction().stream()
                .filter(paragraph -> !paragraph.skipped())
                .map(language)
                .filter(text -> text != null && !text.isBlank())
                .map(String::strip)
                .collect(Collectors.joining("\n\n"));
    }

    /** What the server would refuse, found before anything is sent. */
    static List<String> problems(final Proposal proposal) {
        final List<String> problems = new ArrayList<>();

        if (introduction(proposal, Paragraph::sv).length() > MAX_INTRODUCTION) {
            problems.add("The introduction is longer than " + MAX_INTRODUCTION + " characters");
        }
        if (proposal.chapters().isEmpty()) {
            problems.add("No chapters");
        }
        for (final Chapter chapter : proposal.chapters()) {
            final String where = chapter.title() == null ? "a chapter" : chapter.title().sv();

            title(problems, where, chapter.title());
            items(problems, where, chapter.items());
            for (final Section section : chapter.sections()) {
                if (!section.skipped()) {
                    final String inSection = where + " / " + (section.title() == null ? "a section" : section.title().sv());

                    title(problems, inSection, section.title());
                    items(problems, inSection, section.items());
                }
            }
        }
        return problems;
    }

    private static void title(final List<String> problems, final String where, final @Nullable Text title) {
        if (title == null || title.sv() == null || title.sv().isBlank()) {
            problems.add(where + ": no Swedish title");
        } else if (title.sv().strip().length() > MAX_TITLE || title.en() != null && title.en().strip().length() > MAX_TITLE) {
            problems.add(where + ": a title longer than " + MAX_TITLE + " characters");
        }
    }

    private static void items(final List<String> problems, final String where, final List<Item> items) {
        for (int index = 0; index < items.size(); index++) {
            final Item item = items.get(index);

            if (item.skipped()) {
                continue;
            }
            if (item.type() == null || item.type().isBlank()) {
                problems.add(where + ", item " + (index + 1) + ": no type");
            }
            if (item.text() == null || item.text().sv() == null || item.text().sv().isBlank()) {
                problems.add(where + ", item " + (index + 1) + ": no Swedish text");
            } else if (item.text().sv().strip().length() > MAX_ITEM_TEXT || item.text().en() != null && item.text().en().strip().length() > MAX_ITEM_TEXT) {
                problems.add(where + ", item " + (index + 1) + ": longer than " + MAX_ITEM_TEXT + " characters");
            }
        }
    }

    private static Set<String> typesUsed(final Proposal proposal) {
        final Set<String> types = new TreeSet<>();

        for (final Chapter chapter : proposal.chapters()) {
            included(chapter.items()).forEach(item -> types.add(item.type()));
            chapter.sections().stream().filter(section -> !section.skipped())
                    .forEach(section -> included(section.items()).forEach(item -> types.add(item.type())));
        }
        return types;
    }

    private static List<Item> included(final List<Item> items) {
        return items.stream().filter(item -> !item.skipped()).toList();
    }

    /** Chapters, sections and items by type, as sent. */
    static Map<String, Integer> counts(final Proposal proposal) {
        final Map<String, Integer> counts = new LinkedHashMap<>();

        counts.put("chapters", proposal.chapters().size());
        counts.put("sections", 0);
        for (final Chapter chapter : proposal.chapters()) {
            included(chapter.items()).forEach(item -> counts.merge(item.type(), 1, Integer::sum));
            for (final Section section : chapter.sections()) {
                if (!section.skipped()) {
                    counts.merge("sections", 1, Integer::sum);
                    included(section.items()).forEach(item -> counts.merge(item.type(), 1, Integer::sum));
                }
            }
        }
        return counts;
    }

    private static String summary(final Proposal proposal) {
        return counts(proposal).entrySet().stream().map(entry -> entry.getValue() + " " + entry.getKey()).collect(Collectors.joining(", "))
                + ", an introduction of " + proposal.introduction().stream().filter(paragraph -> !paragraph.skipped()).count() + " paragraphs";
    }

    private Proposal read() throws IOException {
        final Path source = properties.proposal();

        if (!Files.exists(source)) {
            throw new IllegalStateException("No proposal at " + source + "; run propose first");
        }
        return jsonMapper.readValue(source.toFile(), Proposal.class);
    }

    private void save(final boolean dryRun, final Map<String, Object> result) throws IOException {
        final Path target = properties.results().resolve(dryRun ? "guide-dry-run.json" : "guide.json");

        Files.createDirectories(target.getParent());
        jsonMapper.writerWithDefaultPrettyPrinter().writeValue(target.toFile(), result);
    }
}
