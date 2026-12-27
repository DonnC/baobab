package com.baobab.core.print;

/**
 * Choices for one PDF. Paper size and margins come from the HTML's own {@code @page} rule, and the title, author
 * and language from its {@code <title>}, {@code <meta name="author">} and {@code <html lang>}.
 *
 * @param accessible tagged for screen readers (PDF/UA): every image needs {@code alt} and every link a {@code title}
 * @param maxPages   refuse a document longer than this many pages; 0 for the renderer's default limit
 */
public record BaobabPdfOptions(boolean accessible, int maxPages) {
    public static final BaobabPdfOptions DEFAULT = new BaobabPdfOptions(false, 0);

    public BaobabPdfOptions accessibleToo() {
        return new BaobabPdfOptions(true, maxPages);
    }

    public BaobabPdfOptions withMaxPages(int pages) {
        return new BaobabPdfOptions(accessible, pages);
    }
}
