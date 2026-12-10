package com.collect.worker.crawler;

import com.collect.worker.es.SpiderContentDoc;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrawlerContentComparisonTest {

    @Test
    void hasSameContentAndImages_shouldMatchBothFields() {
        SpiderContentDoc existing = new SpiderContentDoc();
        existing.setContent("article body");
        existing.setImages(List.of("images/first.jpg", "images/second.png"));

        assertTrue(CrawlerEngine.hasSameContentAndImages(
                existing, "article body", List.of("images/first.jpg", "images/second.png")));
        assertFalse(CrawlerEngine.hasSameContentAndImages(
                existing, "updated body", List.of("images/first.jpg", "images/second.png")));
        assertFalse(CrawlerEngine.hasSameContentAndImages(
                existing, "article body", List.of("images/first.jpg")));
        assertFalse(CrawlerEngine.hasSameContentAndImages(null, "article body", List.of()));
    }

    @Test
    void hasSameContentAndImages_shouldTreatNullImagesAsEmpty() {
        SpiderContentDoc existing = new SpiderContentDoc();
        existing.setContent("article body");

        assertTrue(CrawlerEngine.hasSameContentAndImages(existing, "article body", List.of()));
    }

    @Test
    void shouldSkipUnchangedContent_shouldNotCompareWhenForceOverwriting() {
        SpiderContentDoc existing = new SpiderContentDoc();
        existing.setContent("article body");
        existing.setImages(List.of("images/first.jpg"));

        assertFalse(CrawlerEngine.shouldSkipUnchangedContent(
                existing, "article body", List.of("images/first.jpg"), true));
        assertTrue(CrawlerEngine.shouldSkipUnchangedContent(
                existing, "article body", List.of("images/first.jpg"), false));
    }

    @Test
    void shouldEnqueueDiscoveredUrls_onlyWhenContentChanged() {
        // 非覆盖模式：沿用 ES 内容比较结果
        assertFalse(CrawlerEngine.shouldEnqueueDiscoveredUrls(false, false, true, true));
        assertTrue(CrawlerEngine.shouldEnqueueDiscoveredUrls(false, false, false, false));
    }

    @Test
    void shouldEnqueueDiscoveredUrls_overwriteModeComparesMinioHtml() {
        // 覆盖且不强制覆盖：只看 MinIO 源码是否变化，与 ES 内容无关
        assertTrue(CrawlerEngine.shouldEnqueueDiscoveredUrls(true, false, true, true));
        assertFalse(CrawlerEngine.shouldEnqueueDiscoveredUrls(true, false, false, false));
        // 强制覆盖：回退到 ES 内容比较
        assertFalse(CrawlerEngine.shouldEnqueueDiscoveredUrls(true, true, true, true));
        assertTrue(CrawlerEngine.shouldEnqueueDiscoveredUrls(true, true, false, false));
    }

    @Test
    void hasSameBytes_shouldIdentifyUnchangedAndChangedMinioContent() {
        assertTrue(CrawlerEngine.hasSameBytes(new byte[] {1, 2}, new byte[] {1, 2}));
        assertFalse(CrawlerEngine.hasSameBytes(new byte[] {1, 2}, new byte[] {1, 3}));
        assertFalse(CrawlerEngine.hasSameBytes(null, new byte[] {1, 2}));
    }

    @Test
    void shouldSaveHtmlSource_onlyWhenChangedUnlessForced() {
        assertFalse(CrawlerEngine.shouldSaveHtmlSource("same html", "same html", false));
        assertTrue(CrawlerEngine.shouldSaveHtmlSource("old html", "new html", false));
        assertTrue(CrawlerEngine.shouldSaveHtmlSource(null, "new html", false));
        assertTrue(CrawlerEngine.shouldSaveHtmlSource("same html", "same html", true));
    }

    @Test
    void shouldReadCachedHtml_forAnyPageWhenNotOverwriting() {
        assertTrue(CrawlerEngine.shouldReadCachedHtml(false, false, false));
        assertFalse(CrawlerEngine.shouldReadCachedHtml(false, true, false));
        assertTrue(CrawlerEngine.shouldReadCachedHtml(true, false, false));
        assertFalse(CrawlerEngine.shouldReadCachedHtml(true, true, true));
    }

    @Test
    void shouldSkipCachedDiscoveredUrl_whenEitherCacheHasEntryAndNotOverwriting() {
        assertTrue(CrawlerEngine.shouldSkipCachedDiscoveredUrl(true, false, false, false));
        assertTrue(CrawlerEngine.shouldSkipCachedDiscoveredUrl(false, true, false, false));
        assertFalse(CrawlerEngine.shouldSkipCachedDiscoveredUrl(false, false, false, false));
        assertFalse(CrawlerEngine.shouldSkipCachedDiscoveredUrl(true, false, true, false));
        assertFalse(CrawlerEngine.shouldSkipCachedDiscoveredUrl(true, false, false, true));
    }
}
