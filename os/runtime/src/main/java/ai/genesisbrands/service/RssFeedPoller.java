package ai.genesisbrands.service;

import ai.genesisbrands.model.IngestionEvent.Kind;
import ai.genesisbrands.model.RssFeedSource;
import ai.genesisbrands.platform.web.WebsiteReader;
import ai.genesisbrands.repository.RssFeedSourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Polls registered RSS feeds on a configurable schedule and submits new items into the
 * ingestion pipeline. Uses {@link WebsiteReader} for all HTTP fetches so that SSRF
 * protection is applied to every admin-entered feed URL.
 *
 * <p>The poller is inert when no {@link IngestionExecutionService} bean is available.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RssFeedPoller {

    private final RssFeedSourceRepository feedRepository;
    private final ObjectProvider<IngestionExecutionService> ingestionProvider;
    private final WebsiteReader websiteReader;

    @Scheduled(fixedDelayString = "${genesis.rss.poll-interval-ms:3600000}")
    public void pollAll() {
        IngestionExecutionService ingestion = ingestionProvider.getIfAvailable();
        if (ingestion == null) {
            log.debug("RssFeedPoller: IngestionExecutionService not available — skipping");
            return;
        }

        List<RssFeedSource> feeds = feedRepository.findByEnabledTrue();
        for (RssFeedSource feed : feeds) {
            if (!isDue(feed)) continue;
            try {
                pollFeed(feed, ingestion);
            } catch (Exception e) {
                log.warn("RssFeedPoller: failed to poll feed {} ({}): {}", feed.getTitle(), feed.getUrl(), e.getMessage());
            }
        }
    }

    /** Polls a single feed regardless of its schedule. Used by the admin "Poll Now" action. */
    public void pollNow(RssFeedSource feed) {
        IngestionExecutionService ingestion = ingestionProvider.getIfAvailable();
        if (ingestion == null) {
            log.warn("RssFeedPoller: IngestionExecutionService not available — cannot poll");
            return;
        }
        try {
            pollFeed(feed, ingestion);
        } catch (Exception e) {
            log.warn("RssFeedPoller: manual poll failed for feed {} ({}): {}", feed.getTitle(), feed.getUrl(), e.getMessage());
            throw new RuntimeException("Poll failed: " + e.getMessage(), e);
        }
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    private boolean isDue(RssFeedSource feed) {
        if (feed.getLastCheckedAt() == null) return true;
        Instant nextCheck = feed.getLastCheckedAt().plus(feed.getCheckIntervalHours(), ChronoUnit.HOURS);
        return Instant.now().isAfter(nextCheck);
    }

    private void pollFeed(RssFeedSource feed, IngestionExecutionService ingestion) throws Exception {
        log.info("RssFeedPoller: polling feed '{}' at {}", feed.getTitle(), feed.getUrl());

        String xml = websiteReader.fetchText(feed.getUrl());
        List<RssItem> items = parseItems(xml);

        int submitted = 0;
        for (RssItem item : items) {
            if (item.link() == null || item.link().isBlank()) continue;
            try {
                ingestion.runSingleItem(Kind.SINGLE_URL, item.link(), feed.getLayer(),
                        "blog", null, false, null);
                submitted++;
            } catch (Exception e) {
                log.debug("RssFeedPoller: could not submit {} — {}", item.link(), e.getMessage());
            }
        }

        feed.setLastCheckedAt(Instant.now());
        feed.setLastItemCount(submitted);
        feedRepository.save(feed);
        log.info("RssFeedPoller: submitted {} items from '{}'", submitted, feed.getTitle());
    }

    private static List<RssItem> parseItems(String xml) {
        List<RssItem> items = new ArrayList<>();
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            // Disable external entity expansion (XXE protection)
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            Document doc = factory.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(xml)));
            doc.getDocumentElement().normalize();

            // Handle both RSS <item> and Atom <entry> elements
            NodeList itemNodes = doc.getElementsByTagName("item");
            if (itemNodes.getLength() == 0) {
                itemNodes = doc.getElementsByTagName("entry");
            }

            for (int i = 0; i < itemNodes.getLength(); i++) {
                Node node = itemNodes.item(i);
                if (node.getNodeType() != Node.ELEMENT_NODE) continue;
                Element el = (Element) node;

                String title = text(el, "title");
                String link  = text(el, "link");
                // Atom feeds use <link href="..."/> instead of text content
                if ((link == null || link.isBlank()) && el.getElementsByTagName("link").getLength() > 0) {
                    Node linkNode = el.getElementsByTagName("link").item(0);
                    if (linkNode instanceof Element linkEl) {
                        link = linkEl.getAttribute("href");
                    }
                }
                String content = text(el, "content:encoded");
                if (content == null || content.isBlank()) content = text(el, "description");
                if (content == null || content.isBlank()) content = text(el, "content");
                String pubDate = text(el, "pubDate");
                if (pubDate == null) pubDate = text(el, "published");
                if (pubDate == null) pubDate = text(el, "updated");

                items.add(new RssItem(title, link, content, pubDate));
            }
        } catch (Exception e) {
            log.warn("RssFeedPoller: failed to parse RSS XML: {}", e.getMessage());
        }
        return items;
    }

    private static String text(Element el, String tagName) {
        NodeList nodes = el.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) return null;
        String content = nodes.item(0).getTextContent();
        return content == null || content.isBlank() ? null : content.strip();
    }

    private record RssItem(String title, String link, String content, String pubDate) {}
}
