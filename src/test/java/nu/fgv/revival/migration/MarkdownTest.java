package nu.fgv.revival.migration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownTest {

    @Test
    void escapesInlineControlCharacters() {
        assertThat(Markdown.escape("a *b* [c] _d_ #e")).isEqualTo("a \\*b\\* \\[c\\] \\_d\\_ \\#e");
    }

    @Test
    void escapesLineStartsThatWouldBecomeBlocks() {
        assertThat(Markdown.escape("- not a list")).isEqualTo("\\- not a list");
        assertThat(Markdown.escape("1. not a list")).isEqualTo("1\\. not a list");
        assertThat(Markdown.escape("10 000 kr - ungefär")).isEqualTo("10 000 kr - ungefär");
    }
}
