package com.baobab.core.print;

/**
 * Choices for one PDF. Paper size and margins come from the HTML's own {@code @page} rule, and the title, author
 * and language from its {@code <title>}, {@code <meta name="author">} and {@code <html lang>}.
 *
 * @param accessible tagged for screen readers (PDF/UA): every image needs {@code alt} and every link a {@code title}
 * @param maxPages   refuse a document longer than this many pages; 0 for the renderer's default limit
 * @param rollWidthMm receipt roll paper this many mm wide (such as 58 or 80): one page exactly as long as the content,
 *                    with 3 mm margins, in place of the HTML's own page size; 0 for sheets
 */
public record BaobabPdfOptions(boolean accessible, int maxPages, int rollWidthMm) {
    public static final BaobabPdfOptions DEFAULT = new BaobabPdfOptions(false, 0, 0);

    public BaobabPdfOptions(boolean accessible, int maxPages) {
        this(accessible, maxPages, 0);
    }

    /** Receipt roll paper {@code widthMm} wide (20 to 120): one page as long as the content. */
    public BaobabPdfOptions withRoll(int widthMm) {
        return new BaobabPdfOptions(accessible, maxPages, Math.max(20, Math.min(120, widthMm)));
    }

    public BaobabPdfOptions accessibleToo() {
        return new BaobabPdfOptions(true, maxPages, rollWidthMm);
    }

    public BaobabPdfOptions withMaxPages(int pages) {
        return new BaobabPdfOptions(accessible, pages, rollWidthMm);
    }
}
