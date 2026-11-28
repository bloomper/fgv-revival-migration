package nu.fgv.revival.migration;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * What {@code propose} read from the Word document, for a person to read and correct before {@code apply} builds the
 * draft from it. Keys starting with {@code _} are notes and are never sent; {@code _skip} leaves a paragraph, section
 * or item out.
 *
 * @param _source     the Word document it was read from
 * @param _warnings   what the document holds that the proposal could not take, or that needs a look
 * @param introduction the introduction's paragraphs, in Markdown, joined by blank lines
 * @param chapters    in order; each chapter's title is its heading as written, letter and all, since the text refers
 *                    to chapters by letter ("se kapitel B")
 */
public record Proposal(@Nullable String _source,
                       List<Warning> _warnings,
                       List<Paragraph> introduction,
                       List<Chapter> chapters) {

    /** Swedish and English text; English is optional and is usually added in the draft. */
    public record Text(String sv, @Nullable String en) {
    }

    public record Paragraph(String sv, @Nullable String en, @Nullable Boolean _skip, @Nullable String _note) {

        boolean skipped() {
            return Boolean.TRUE.equals(_skip);
        }
    }

    /** Items before the chapter's first section, then its sections. */
    public record Chapter(Text title, List<Item> items, List<Section> sections) {
    }

    public record Section(Text title, List<Item> items, @Nullable Boolean _skip) {

        boolean skipped() {
            return Boolean.TRUE.equals(_skip);
        }
    }

    /**
     * @param type a guide item type id in Nyuppsättning: {@code TIP}, {@code REQUIREMENT}, {@code QUESTION},
     *             {@code TEXT}, or the id of a type a super admin added
     * @param text Markdown
     */
    public record Item(String type, Text text, @Nullable Boolean _skip, @Nullable String _note) {

        boolean skipped() {
            return Boolean.TRUE.equals(_skip);
        }
    }

    /**
     * @param code    {@code IMAGE}, {@code TABLE} or {@code UNKNOWN_LABEL}
     * @param chapter the chapter's heading, or null before the first
     * @param section the section's heading, or null
     * @param detail  the label, for {@code UNKNOWN_LABEL}
     */
    public record Warning(String code, @Nullable String chapter, @Nullable String section, @Nullable String detail) {
    }
}
