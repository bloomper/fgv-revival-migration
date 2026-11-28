package nu.fgv.revival.migration;

import nu.fgv.revival.migration.Proposal.Item;
import nu.fgv.revival.migration.Proposal.Warning;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads guide v5 itself, and expects what fgv-revival-spec's {@code contracts/import.md} says it holds (SC-001).
 */
class GuideDocxParserTest {

    private static Proposal proposal;

    @BeforeAll
    static void parse() throws Exception {
        proposal = GuideDocxParser.parse(Path.of("FGV_JK_Nyuppsättningsguide_v5.docx"));
    }

    private static Stream<Item> allItems() {
        return proposal.chapters().stream().flatMap(chapter -> Stream.concat(chapter.items().stream(),
                chapter.sections().stream().flatMap(section -> section.items().stream())));
    }

    @Test
    void readsTheChaptersAndSections() {
        assertThat(proposal.chapters()).hasSize(10);
        assertThat(proposal.chapters()).map(chapter -> chapter.title().sv().substring(0, 2))
                .containsExactly("A.", "B.", "C.", "D.", "E.", "F.", "G.", "H.", "I.", "J.");
        assertThat(proposal.chapters().getFirst().title().sv()).isEqualTo("A. Först: godkännande och tajmning från JK och FGV");
        assertThat(proposal.chapters().stream().mapToInt(chapter -> chapter.sections().size()).sum()).isEqualTo(25);
    }

    @Test
    void typesTheItemsByTheirLabels() {
        assertThat(Applier.counts(proposal)).containsAllEntriesOf(Map.of("TIP", 101, "REQUIREMENT", 19, "TEXT", 28));
        assertThat(Applier.counts(proposal)).doesNotContainKey("QUESTION");
    }

    @Test
    void takesTheIntroductionFromBeforeChapterA() {
        assertThat(proposal.introduction()).hasSize(6);
        assertThat(proposal.introduction().getFirst().sv()).isEqualTo("**Kontinuitetsguide: Nyuppsättning av ett Chalmersspex**");
        assertThat(proposal.introduction()).map(paragraph -> paragraph._note() != null).containsExactly(true, true, false, false, false, false);
    }

    @Test
    void warnsOfThePictureAndTheUnknownLabels() {
        assertThat(proposal._warnings()).containsExactly(
                new Warning("UNKNOWN_LABEL", "B. Boka lokaler och lägg fast er tidslinje", "Kalaslokal", "Om kalaset"),
                new Warning("IMAGE", "B. Boka lokaler och lägg fast er tidslinje", "Tidslinjen", null),
                new Warning("UNKNOWN_LABEL", "D. Nu kan ni ta det lugnare: bygg organisationen", "Första och andra direktionsmötet", "Checklista för mötet"),
                new Warning("UNKNOWN_LABEL", "D. Nu kan ni ta det lugnare: bygg organisationen", "Betalningsalternativ", "Swish"),
                new Warning("UNKNOWN_LABEL", "D. Nu kan ni ta det lugnare: bygg organisationen", "Betalningsalternativ", "BankGiro"));
    }

    @Test
    void keepsALabelBeforeAPictureAsText() {
        final List<Item> timeline = proposal.chapters().get(1).sections().stream()
                .filter(section -> section.title().sv().equals("Tidslinjen")).findFirst().orElseThrow().items();

        assertThat(timeline.get(1).type()).isEqualTo("TEXT");
        assertThat(timeline.get(1).text().sv()).isEqualTo("*Exempel på tidplan för nyuppsättning*");
        assertThat(timeline.get(2).type()).isEqualTo("TIP");
    }

    @Test
    void escapesMarkdownAndLeavesEnglishEmpty() {
        assertThat(allItems()).allSatisfy(item -> assertThat(item.text().en()).isNull());
        assertThat(allItems().filter(item -> item.text().sv().contains("Konferens & Restauranger"))).isNotEmpty();
        assertThat(Applier.problems(proposal)).isEmpty();
    }
}
