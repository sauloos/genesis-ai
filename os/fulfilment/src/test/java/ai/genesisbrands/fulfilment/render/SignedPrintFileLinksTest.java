package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SignedPrintFileLinksTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String FORMATS = """
        [{"key":"pdf","mime":"application/pdf","storageKey":"fulfilment/assets/c1/a1/print.pdf"},
         {"key":"print-png","mime":"image/png","storageKey":"fulfilment/assets/c1/a1/print.png"}]""";

    private final PrintFileSigner signer = new PrintFileSigner(KEY);
    private final ClientAssetRepository assets = mock(ClientAssetRepository.class);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void tokensVerifyUntilTheyExpireAndRefuseTampering() {
        Instant now = Instant.parse("2026-11-29T10:00:00Z");
        String t = signer.sign("application/pdf\nfulfilment/assets/x.pdf", now.plusSeconds(60));
        assertThat(signer.verify(t, now)).contains("application/pdf\nfulfilment/assets/x.pdf");
        assertThat(signer.verify(t, now.plusSeconds(61))).isEmpty();

        String forged = Base64.getUrlEncoder().withoutPadding()
            .encodeToString((now.plusSeconds(60).getEpochSecond() + "\napplication/pdf\nfulfilment/assets/other.pdf").getBytes())
            + t.substring(t.indexOf('.'));
        assertThat(signer.verify(forged, now)).isEmpty();
        assertThat(signer.verify("garbage", now)).isEmpty();
        assertThat(new PrintFileSigner(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}).repeat(1)).ready()).isFalse();
        byte[] other = new byte[32];
        other[0] = 1;
        assertThat(new PrintFileSigner(Base64.getEncoder().encodeToString(other)).verify(t, now)).isEmpty();
    }

    @Test
    void linksPointAtThePrintPdfKeyedByPrintArea() {
        when(assets.findById("a1")).thenReturn(Optional.of(asset("c1")));
        SignedPrintFileLinks links = links("https://www.example.test/");
        PrintTemplate t = template("{\"trim\":{\"w\":85,\"h\":55,\"unit\":\"mm\"},\"printAreas\":[{\"key\":\"front\",\"x\":0,\"y\":0,\"w\":85,\"h\":55}]}");

        Map<String, String> out = links.linksFor(resource("c1"), t);
        assertThat(out).containsOnlyKeys("front");
        String url = out.get("front");
        assertThat(url).startsWith("https://www.example.test/api/print-files/").endsWith(".pdf");
        String token = url.substring(url.lastIndexOf('/') + 1).replace(".pdf", "");
        assertThat(signer.verify(token, Instant.now())).contains("application/pdf\nfulfilment/assets/c1/a1/print.pdf");
    }

    @Test
    void rasterSpecsGetThePrintPngAndNoAreaMeansDefault() {
        when(assets.findById("a1")).thenReturn(Optional.of(asset("c1")));
        Map<String, String> out = links("https://x.test").linksFor(resource("c1"),
            template("{\"trim\":{\"w\":300,\"h\":400,\"unit\":\"mm\"},\"printFile\":\"png\"}"));
        assertThat(out).containsOnlyKeys("default");
        assertThat(out.get("default")).endsWith(".png");
    }

    @Test
    void anotherClientsAssetIsNeverLinked() {
        when(assets.findById("a1")).thenReturn(Optional.of(asset("someone-else")));
        assertThat(links("https://x.test").linksFor(resource("c1"), template("{\"trim\":{\"w\":1,\"h\":1}}"))).isEmpty();
    }

    @Test
    void noLinksWithoutAKeyOrABaseUrl() {
        when(assets.findById("a1")).thenReturn(Optional.of(asset("c1")));
        assertThat(links("").linksFor(resource("c1"), null)).isEmpty();
        SignedPrintFileLinks noKey = new SignedPrintFileLinks(assets, new PrintFileSigner(""), mapper, "https://x.test", Duration.ofDays(7));
        assertThat(noKey.linksFor(resource("c1"), null)).isEmpty();
    }

    @Test
    void theControllerServesOnlyValidFulfilmentTokens() throws Exception {
        BlobStorageService blobs = mock(BlobStorageService.class);
        when(blobs.download("fulfilment/assets/c1/a1/print.pdf")).thenReturn(new byte[]{'%', 'P', 'D', 'F'});
        PrintFileController c = new PrintFileController(signer, blobs);
        String ok = signer.sign("application/pdf\nfulfilment/assets/c1/a1/print.pdf", Instant.now().plusSeconds(60));
        assertThat(c.file(ok + ".pdf").getBody()).hasSize(4);
        String outside = signer.sign("application/pdf\nbrands/secret.pdf", Instant.now().plusSeconds(60));
        assertThat(c.file(outside + ".pdf").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(c.file("nope.pdf").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(new PrintFileController.Routes().exempts("/api/print-files/abc.pdf")).isTrue();
        assertThat(new PrintFileController.Routes().exempts("/api/client/assets")).isFalse();
    }

    private SignedPrintFileLinks links(String base) {
        return new SignedPrintFileLinks(assets, signer, mapper, base, Duration.ofDays(7));
    }

    private static ClientAsset asset(String clientRef) {
        ClientAsset a = new ClientAsset();
        a.setId("a1");
        a.setClientRef(clientRef);
        a.setFormatsJson(FORMATS);
        return a;
    }

    private static ClientResource resource(String clientRef) {
        ClientResource r = new ClientResource();
        r.setClientRef(clientRef);
        r.setAssetId("a1");
        return r;
    }

    private static PrintTemplate template(String spec) {
        PrintTemplate t = new PrintTemplate();
        t.setPrintSpecJson(spec);
        return t;
    }
}
