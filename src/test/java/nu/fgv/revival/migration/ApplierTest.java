package nu.fgv.revival.migration;

import nu.fgv.revival.migration.Proposal.Chapter;
import nu.fgv.revival.migration.Proposal.Item;
import nu.fgv.revival.migration.Proposal.Paragraph;
import nu.fgv.revival.migration.Proposal.Section;
import nu.fgv.revival.migration.Proposal.Text;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApplierTest {

    private static Proposal proposal(final List<Item> items, final List<Section> sections) {
        return new Proposal(null, List.of(), List.of(new Paragraph("Intro", null, null, null)),
                List.of(new Chapter(new Text("A. Först", null), items, sections)));
    }

    @Test
    void findsWhatTheServerWouldRefuse() {
        final Proposal proposal = proposal(
                List.of(new Item("TIP", new Text(" ", null), null, null), new Item("", new Text("x".repeat(5_001), null), null, null)),
                List.of(new Section(new Text("", null), List.of(), null)));

        assertThat(Applier.problems(proposal)).containsExactly(
                "A. Först, item 1: no Swedish text",
                "A. Först, item 2: no type",
                "A. Först, item 2: longer than 5000 characters",
                "A. Först / : no Swedish title");
    }

    @Test
    void leavesOutWhatIsSkipped() {
        final Proposal proposal = proposal(
                List.of(new Item("TIP", new Text("Ett tips", null), null, null), new Item("", new Text("", null), true, null)),
                List.of(new Section(new Text("", null), List.of(new Item("KRAV", new Text("", null), null, null)), true)));

        assertThat(Applier.problems(proposal)).isEmpty();
        assertThat(Applier.counts(proposal)).containsExactly(
                java.util.Map.entry("chapters", 1), java.util.Map.entry("sections", 0), java.util.Map.entry("TIP", 1));
    }
}
