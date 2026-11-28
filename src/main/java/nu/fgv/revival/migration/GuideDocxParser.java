package nu.fgv.revival.migration;

import nu.fgv.revival.migration.Proposal.Chapter;
import nu.fgv.revival.migration.Proposal.Item;
import nu.fgv.revival.migration.Proposal.Paragraph;
import nu.fgv.revival.migration.Proposal.Section;
import nu.fgv.revival.migration.Proposal.Text;
import nu.fgv.revival.migration.Proposal.Warning;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHyperlink;
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.jspecify.annotations.Nullable;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrBase;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Reads a Word document in guide v5's layout into a proposal. The rules are those of Nyuppsättning's former import
 * ({@code fgv-revival-spec} {@code specs/003-m2-guide/contracts/import.md}):
 * <ul>
 *     <li>Everything before the first chapter heading is the introduction.</li>
 *     <li>A level 1 heading starting with A–J and {@code .}, {@code )} or a space is a chapter; a level 2 heading a
 *     section.</li>
 *     <li>A short plain paragraph followed by list items is a label: "Praktiska tips" makes them {@code TIP} items,
 *     "Krav" {@code REQUIREMENT} and "Att ta reda på" {@code QUESTION}. Any other label becomes a {@code TEXT} item
 *     itself, its list items {@code TEXT} items, and a warning.</li>
 *     <li>A deeper list item is appended to the item above as a nested list; any other paragraph is a {@code TEXT}
 *     item. Pictures and tables are left out, with a warning.</li>
 *     <li>Bold, italics and links become Markdown; everything else is escaped so it reads as in Word.</li>
 * </ul>
 */
final class GuideDocxParser {

    static final int MAX_LABEL_LENGTH = 40;
    /** An introduction paragraph this short, before the first longer one, is probably the title page, and gets a note. */
    static final int SHORT_LINE = 80;

    private static final Pattern CHAPTER_HEADING = Pattern.compile("^\\s*([A-Za-zÅÄÖåäö])(?:[.)]|\\s)\\s*(.*)$");
    private static final List<String> LETTERS = List.of("A", "B", "C", "D", "E", "F", "G", "H", "I", "J");
    private static final Map<String, String> LABELS = Map.of(
            "praktiska tips", "TIP",
            "krav", "REQUIREMENT",
            "att ta reda på", "QUESTION");

    private GuideDocxParser() {
    }

    /** Refuses a document whose chapters are not exactly A–J, each once. */
    static Proposal parse(final Path docx) throws IOException {
        try (InputStream in = Files.newInputStream(docx); XWPFDocument document = new XWPFDocument(in)) {
            return new Walk(document).run(docx.getFileName().toString());
        }
    }

    private static final class ItemBuilder {

        private final String type;
        private final StringBuilder text;
        private @Nullable String note;

        ItemBuilder(final String type, final String text) {
            this.type = type;
            this.text = new StringBuilder(text);
        }

        void appendNested(final int level, final String nested) {
            text.append("\n\n").append("  ".repeat(Math.max(0, level - 1))).append("- ").append(nested);
        }

        Item build() {
            return new Item(type, new Text(text.toString(), null), null, note);
        }
    }

    private record SectionBuilder(String title, List<ItemBuilder> items) {
    }

    private record ChapterBuilder(String letter, String title, List<ItemBuilder> items, List<SectionBuilder> sections) {
    }

    /** One pass over the document body, keeping the current chapter, section and label. */
    private static final class Walk {

        private final XWPFDocument document;
        private final List<IBodyElement> elements;
        private final List<Paragraph> introduction = new ArrayList<>();
        private final List<ChapterBuilder> chapters = new ArrayList<>();
        private final List<Warning> warnings = new ArrayList<>();
        private final Set<String> chapterProblems = new LinkedHashSet<>();
        private final Set<String> seen = new LinkedHashSet<>();

        private @Nullable ChapterBuilder chapter;
        private @Nullable SectionBuilder section;
        private @Nullable String label;
        private @Nullable ItemBuilder lastItem;
        /** Problems after a heading that is not a chapter are not attributed to the chapter before it. */
        private boolean outsideChapter;

        Walk(final XWPFDocument document) {
            this.document = document;
            this.elements = document.getBodyElements();
        }

        Proposal run(final String source) {
            for (int index = 0; index < elements.size(); index++) {
                final IBodyElement element = elements.get(index);

                if (element instanceof XWPFTable) {
                    warn("TABLE", null);
                    label = null;
                } else if (element instanceof final XWPFParagraph paragraph) {
                    paragraph(paragraph, index);
                }
            }
            requireChapters();
            return new Proposal(source, warnings, introduction, chapters.stream().map(Walk::build).toList());
        }

        private static Chapter build(final ChapterBuilder chapter) {
            return new Chapter(new Text(chapter.title(), null),
                    chapter.items().stream().map(ItemBuilder::build).toList(),
                    chapter.sections().stream()
                            .map(section -> new Section(new Text(section.title(), null), section.items().stream().map(ItemBuilder::build).toList(), null))
                            .toList());
        }

        private void paragraph(final XWPFParagraph paragraph, final int index) {
            if (hasPicture(paragraph)) {
                warn("IMAGE", null);
            }

            final String raw = rawText(paragraph).strip();
            final int heading = headingLevel(paragraph);

            if (raw.isEmpty()) {
                return;
            }
            if (heading == 1) {
                startChapter(raw);
                return;
            }
            if (outsideChapter) {
                return;
            }
            if (chapter == null) {
                final String text = inlineMarkdown(paragraph);

                final boolean titlePage = introduction.stream().allMatch(earlier -> earlier._note() != null) && raw.length() < SHORT_LINE;

                introduction.add(new Paragraph(text, null, null,
                        titlePage ? "On the title page? Set \"_skip\": true to leave it out of the introduction" : null));
                return;
            }
            if (heading == 2) {
                section = new SectionBuilder(raw, new ArrayList<>());
                chapter.sections().add(section);
                label = null;
                lastItem = null;
                return;
            }

            final Integer listLevel = listLevel(paragraph);

            if (listLevel != null) {
                if (listLevel > 0 && lastItem != null) {
                    lastItem.appendNested(listLevel, inlineMarkdown(paragraph));
                } else {
                    add(new ItemBuilder(label == null ? "TEXT" : label, inlineMarkdown(paragraph)));
                }
                return;
            }
            if (raw.length() < MAX_LABEL_LENGTH && nextIsListItem(index)) {
                final String known = LABELS.get(normalizeLabel(raw));

                if (known != null) {
                    label = known;
                    lastItem = null;
                } else {
                    final ItemBuilder item = new ItemBuilder("TEXT", inlineMarkdown(paragraph));

                    item.note = "The label \"" + raw + "\" of the list below; its items are TEXT. Make it bold, or retype the list";
                    add(item);
                    warn("UNKNOWN_LABEL", raw);
                    label = "TEXT";
                    lastItem = null;
                }
                return;
            }
            label = null;
            add(new ItemBuilder("TEXT", inlineMarkdown(paragraph)));
        }

        private void startChapter(final String heading) {
            final Matcher matcher = CHAPTER_HEADING.matcher(heading);

            label = null;
            section = null;
            lastItem = null;
            chapter = null;
            outsideChapter = true;
            if (!matcher.matches()) {
                chapterProblems.add(heading.length() > 20 ? heading.substring(0, 20) + "…" : heading);
                return;
            }

            final String letter = matcher.group(1).toUpperCase(Locale.ROOT);

            if (!LETTERS.contains(letter) || !seen.add(letter)) {
                chapterProblems.add(letter);
                return;
            }
            outsideChapter = false;
            chapter = new ChapterBuilder(letter, heading, new ArrayList<>(), new ArrayList<>());
            chapters.add(chapter);
        }

        private void requireChapters() {
            final Set<String> problems = new TreeSet<>(chapterProblems);

            for (final String letter : LETTERS) {
                if (!seen.contains(letter)) {
                    problems.add(letter);
                }
            }
            if (!problems.isEmpty()) {
                throw new IllegalArgumentException("The chapters must be A–J, each once, as level 1 headings; check: " + String.join(", ", problems));
            }
            if (!List.copyOf(seen).equals(LETTERS)) {
                throw new IllegalArgumentException("The chapters are not in order A–J: " + String.join(", ", seen));
            }
        }

        private void add(final ItemBuilder item) {
            Objects.requireNonNull(chapter);
            (section == null ? chapter.items() : section.items()).add(item);
            lastItem = item;
        }

        private void warn(final String code, final @Nullable String detail) {
            warnings.add(new Warning(code, chapter == null ? null : chapter.title(), section == null ? null : section.title(), detail));
        }

        private boolean nextIsListItem(final int index) {
            for (int next = index + 1; next < elements.size(); next++) {
                if (!(elements.get(next) instanceof final XWPFParagraph paragraph) || hasPicture(paragraph)) {
                    return false;
                }
                if (!rawText(paragraph).isBlank()) {
                    return listLevel(paragraph) != null && headingLevel(paragraph) == 0;
                }
            }
            return false;
        }

        /** Built-in "Heading 1" and "Heading 2" in any language, by name or by outline level. */
        private int headingLevel(final XWPFParagraph paragraph) {
            final Integer outline = outlineLevel(paragraph.getCTP().getPPr());

            if (outline != null && outline <= 1) {
                return outline + 1;
            }

            final XWPFStyle style = paragraph.getStyleID() == null || document.getStyles() == null
                    ? null : document.getStyles().getStyle(paragraph.getStyleID());

            if (style == null) {
                return 0;
            }

            final String name = style.getName() == null ? "" : style.getName().toLowerCase(Locale.ROOT);

            if ("heading 1".equals(name)) {
                return 1;
            }
            if ("heading 2".equals(name)) {
                return 2;
            }

            final Integer styleOutline = outlineLevel(style.getCTStyle().getPPr());

            return styleOutline != null && styleOutline <= 1 ? styleOutline + 1 : 0;
        }

        private String inlineMarkdown(final XWPFParagraph paragraph) {
            final List<Segment> segments = new ArrayList<>();

            for (final XWPFRun run : paragraph.getRuns()) {
                final String text = run.text();

                if (text == null || text.isEmpty()) {
                    continue;
                }

                final String url = run instanceof final XWPFHyperlinkRun link ? url(link) : null;
                final Segment segment = new Segment(text, run.isBold(), run.isItalic(), url);

                if (!segments.isEmpty() && segments.getLast().sameFormat(segment)) {
                    segments.set(segments.size() - 1, segments.getLast().append(text));
                } else {
                    segments.add(segment);
                }
            }
            return segments.stream().map(Walk::toMarkdown).collect(Collectors.joining()).strip();
        }

        private @Nullable String url(final XWPFHyperlinkRun run) {
            final XWPFHyperlink hyperlink = run.getHyperlink(document);

            return hyperlink == null ? null : hyperlink.getURL();
        }

        private static String toMarkdown(final Segment segment) {
            final String text = segment.text().replace("\t", " ");
            final String core = text.strip();

            if (core.isEmpty()) {
                return text.replace("\n", "  \n");
            }

            final int start = text.indexOf(core);
            final String leading = text.substring(0, start);
            final String trailing = text.substring(start + core.length());
            String body = Markdown.escape(core).replace("\n", "  \n");

            if (segment.url() != null) {
                body = "[" + body + "](" + segment.url().replace(" ", "%20").replace(")", "%29") + ")";
            }
            if (segment.bold() && segment.italic()) {
                body = "***" + body + "***";
            } else if (segment.bold()) {
                body = "**" + body + "**";
            } else if (segment.italic()) {
                body = "*" + body + "*";
            }
            return leading + body + trailing;
        }
    }

    private record Segment(String text, boolean bold, boolean italic, @Nullable String url) {

        boolean sameFormat(final Segment other) {
            return bold == other.bold && italic == other.italic && Objects.equals(url, other.url);
        }

        Segment append(final String more) {
            return new Segment(text + more, bold, italic, url);
        }
    }

    private static String normalizeLabel(final String raw) {
        final String label = raw.strip().toLowerCase(Locale.of("sv"));

        return label.endsWith(":") ? label.substring(0, label.length() - 1).strip() : label;
    }

    private static String rawText(final XWPFParagraph paragraph) {
        return paragraph.getText() == null ? "" : paragraph.getText();
    }

    private static boolean hasPicture(final XWPFParagraph paragraph) {
        return paragraph.getRuns().stream().anyMatch(run -> !run.getEmbeddedPictures().isEmpty())
                || paragraph.getCTP().xmlText().contains("<w:drawing") || paragraph.getCTP().xmlText().contains("<w:pict");
    }

    private static @Nullable Integer listLevel(final XWPFParagraph paragraph) {
        if (paragraph.getNumID() == null) {
            return null;
        }
        return paragraph.getNumIlvl() == null ? 0 : paragraph.getNumIlvl().intValue();
    }

    private static @Nullable Integer outlineLevel(final @Nullable CTPPrBase properties) {
        return properties == null || properties.getOutlineLvl() == null ? null : properties.getOutlineLvl().getVal().intValue();
    }
}
