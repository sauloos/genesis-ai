package ai.genesisbrands.fulfilment.render;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.ScreenshotType;
import com.microsoft.playwright.options.WaitUntilState;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * The Playwright (Chromium) rasterizer, registered only when Playwright is on the app's classpath
 * (genesis-brands, through the brand-book agent). It uses the same Chromium as the brand book and
 * the same approach: a small pool of render threads, each owning one Playwright and browser
 * (Playwright objects are not thread-safe), relaunched when the browser dies.
 * <p>
 * Pages run with JavaScript off, and every request other than the page's own temp file and
 * Google Fonts is aborted, so a layout can never reach the network or the host.
 */
@Component
@ConditionalOnClass(name = "com.microsoft.playwright.Playwright")
public class PlaywrightPageRasterizer implements HtmlPageRasterizer {

    private static final Logger log = LoggerFactory.getLogger(PlaywrightPageRasterizer.class);
    private static final int THREADS = 2;
    private static final long TIMEOUT_SECONDS = 90;

    private final List<Playwright> opened = new CopyOnWriteArrayList<>();
    private final ThreadLocal<Playwright> playwright = new ThreadLocal<>();
    private final ThreadLocal<Browser> browser = new ThreadLocal<>();
    private final ExecutorService pool;

    public PlaywrightPageRasterizer() {
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(THREADS, r -> {
            Thread t = new Thread(r, "layout-render-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public byte[] pdf(String html, double widthMm, double heightMm) {
        return withPage(html, 0, 0, 1, page -> page.pdf(new Page.PdfOptions()
            .setPrintBackground(true)
            .setPreferCSSPageSize(true)
            .setWidth(mm(widthMm))
            .setHeight(mm(heightMm))));
    }

    @Override
    public byte[] png(String html, int viewportW, int viewportH, double scale, double[] clip, boolean transparent) {
        return withPage(html, viewportW, viewportH, scale, page -> {
            Page.ScreenshotOptions o = new Page.ScreenshotOptions().setType(ScreenshotType.PNG).setOmitBackground(transparent);
            if (clip != null) o.setClip(clip[0], clip[1], clip[2], clip[3]);
            return page.screenshot(o);
        });
    }

    private byte[] withPage(String html, int vw, int vh, double scale, Function<Page, byte[]> action) {
        Future<byte[]> f = pool.submit(() -> {
            Path file = Files.createTempFile("layout-", ".html");
            try {
                Files.writeString(file, html, StandardCharsets.UTF_8);
                String fileUrl = file.toUri().toString();
                Browser.NewContextOptions opts = new Browser.NewContextOptions().setJavaScriptEnabled(false);
                if (vw > 0 && vh > 0) opts.setViewportSize(vw, vh).setDeviceScaleFactor(scale);
                try (BrowserContext ctx = browser().newContext(opts)) {
                    ctx.route("**/*", route -> {
                        String url = route.request().url();
                        if (url.equals(fileUrl) || url.startsWith("https://fonts.googleapis.com/")
                            || url.startsWith("https://fonts.gstatic.com/") || url.startsWith("data:")) {
                            route.resume();
                        } else {
                            route.abort();
                        }
                    });
                    Page page = ctx.newPage();
                    page.navigate(fileUrl, new Page.NavigateOptions().setWaitUntil(WaitUntilState.NETWORKIDLE)
                        .setTimeout(TIMEOUT_SECONDS * 1000.0));
                    return action.apply(page);
                }
            } finally {
                Files.deleteIfExists(file);
            }
        });
        try {
            return f.get(TIMEOUT_SECONDS + 10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new IllegalStateException("Layout render timed out", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Layout render interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IllegalStateException("Layout render failed: " + cause.getMessage(), cause);
        }
    }

    private Browser browser() {
        Browser b = browser.get();
        if (b != null && b.isConnected()) return b;
        Playwright pw = playwright.get();
        if (pw != null) {
            try { pw.close(); } catch (RuntimeException ignored) { }
            opened.remove(pw);
        }
        pw = Playwright.create();
        opened.add(pw);
        playwright.set(pw);
        b = pw.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        browser.set(b);
        log.info("Layout renderer launched Chromium on {}", Thread.currentThread().getName());
        return b;
    }

    private static String mm(double v) {
        return String.format(Locale.ROOT, "%.3fmm", v);
    }

    @PreDestroy
    public void close() {
        pool.shutdownNow();
        for (Playwright pw : opened) {
            try { pw.close(); } catch (RuntimeException ignored) { }
        }
        opened.clear();
    }
}
