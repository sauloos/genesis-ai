package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowSession;
import ai.genesisbrands.model.Product;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.repository.ProductOptionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CartServiceTest {

    @Mock FlowSessionService sessions;
    @Mock ProductService products;
    @Mock ProductOptionRepository optionRepo;
    @Mock ObjectProvider<ClientGrantsProvider> grantsProvider;
    @Mock ClientGrantsProvider grants;

    private final ObjectMapper json = new ObjectMapper();
    private CartService cart;
    private FlowSession session;

    private final Product pkg = product("pkg", "Brand Package");
    private final Product plans = product("sub", "Subscription");
    private final ProductOption essential = option("pkg", "ess", "Essential", 22900, null, "package.basic", "growth");
    private final ProductOption professional = option("pkg", "pro", "Professional", 44900, null, "package.medium", "pro");
    private final ProductOption premium = option("pkg", "prem", "Premium", 84900, null, "package.high", "pro");
    private final ProductOption starter = option("sub", "st", "Starter", 5900, "month", "plan.starter", null);

    @BeforeEach
    void setUp() {
        cart = new CartService(sessions, products, optionRepo, grantsProvider, json);
        session = new FlowSession();
        when(sessions.get("t")).thenAnswer(i -> session);
        when(sessions.updateContext(eq("t"), anyString())).thenAnswer(i -> {
            session.setContextJson(i.getArgument(1));
            return session;
        });
        when(products.getProduct("pkg")).thenReturn(pkg);
        when(products.getProduct("sub")).thenReturn(plans);
        when(products.listOptions("pkg")).thenReturn(List.of(essential, professional, premium));
        when(products.listOptions("sub")).thenReturn(List.of(starter));
        for (ProductOption o : List.of(essential, professional, premium, starter)) {
            when(products.getOption(o.getProductId(), o.getId())).thenReturn(o);
            when(optionRepo.findByGrantKey(o.getGrantKey())).thenReturn(List.of(o));
        }
        when(grantsProvider.getIfAvailable()).thenReturn(grants);
        when(grants.ownedKeys("c")).thenReturn(Set.of());
    }

    @Test
    void firstPurchasePaysListPrice() {
        List<CartService.CartItem> items = cart.upsert("t", "w1", "pkg", "pro", "c");
        assertThat(items.get(0).priceCents()).isEqualTo(44900);
        assertThat(items.get(0).creditCents()).isNull();
    }

    @Test
    void upgradeCostsTheDifference() {
        when(grants.ownedKeys("c")).thenReturn(Set.of("package.basic"));
        CartService.CartItem pro = cart.upsert("t", "w1", "pkg", "pro", "c").get(0);
        assertThat(pro.priceCents()).isEqualTo(22000);
        assertThat(pro.listPriceCents()).isEqualTo(44900);
        assertThat(pro.creditCents()).isEqualTo(22900);

        when(grants.ownedKeys("c")).thenReturn(Set.of("package.basic", "package.medium"));
        CartService.CartItem prem = cart.upsert("t", "w1", "pkg", "prem", "c").get(0);
        assertThat(prem.priceCents()).isEqualTo(40000); // credit is the dearest owned package
    }

    @Test
    void ownedOrCheaperOptionsAreRefused() {
        when(grants.ownedKeys("c")).thenReturn(Set.of("package.medium"));
        assertThatThrownBy(() -> cart.upsert("t", "w1", "pkg", "pro", "c")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cart.upsert("t", "w1", "pkg", "ess", "c"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Professional");
    }

    @Test
    void planBoughtWithAPackageStartsAfterTheHoneymoon() {
        cart.upsert("t", "w1", "pkg", "ess", "c");
        List<CartService.CartItem> items = cart.upsert("t", "w2", "sub", "st", "c");
        CartService.CartItem plan = items.stream().filter(CartService.CartItem::recurring).findFirst().orElseThrow();
        assertThat(plan.trialDays()).isEqualTo(30);
        assertThat(plan.grantExpiryDays()).isEqualTo(31);
        assertThat(PaymentService.dueToday(items)).isEqualTo(22900);
    }

    @Test
    void planBoughtLaterGetsWhatIsLeftOfTheHoneymoon() {
        when(grants.ownedKeys("c")).thenReturn(Set.of("package.basic"));
        when(grants.grantedAt("c", "package.basic")).thenReturn(Optional.of(Instant.now().minus(Duration.ofDays(10))));
        CartService.CartItem plan = cart.upsert("t", "w2", "sub", "st", "c").get(0);
        assertThat(plan.trialDays()).isEqualTo(20);
    }

    @Test
    void aSecondPlanOfTheSameProductIsRefused() {
        ProductOption growth = option("sub", "gr", "Growth", 10900, "month", "plan.growth", null);
        when(products.listOptions("sub")).thenReturn(List.of(starter, growth));
        when(products.getOption("sub", "gr")).thenReturn(growth);
        when(grants.ownedKeys("c")).thenReturn(Set.of("plan.starter"));
        assertThatThrownBy(() -> cart.upsert("t", "w2", "sub", "gr", "c"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Starter");
    }

    @Test
    void aSubscriberSeesOtherPlansAsSwitchesAndMayChange() {
        ProductOption growth = option("sub", "gr", "Growth", 10900, "month", "plan.growth", null);
        when(products.listOptions("sub")).thenReturn(List.of(starter, growth));
        when(products.getOption("sub", "gr")).thenReturn(growth);
        when(grants.ownedKeys("c")).thenReturn(Set.of("plan.growth"));
        List<CartService.Quote> quotes = cart.quotes(List.of(starter, growth), "c");
        assertThat(quotes.get(0).switchFrom()).isEqualTo("Growth");
        assertThat(quotes.get(0).unavailable()).isNull();
        assertThat(quotes.get(1).owned()).isTrue();
        assertThat(quotes.get(1).switchFrom()).isNull();

        CartService.PlanChange down = cart.planChange("sub", "st", "c");
        assertThat(down.from()).isSameAs(growth);
        assertThat(down.upgrade()).isFalse();
        assertThat(down.item().grantKey()).isEqualTo("plan.starter");
        assertThatThrownBy(() -> cart.planChange("sub", "gr", "c")).hasMessageContaining("already have");
    }

    @Test
    void planChangeNeedsAPlanAndASignedInClient() {
        assertThatThrownBy(() -> cart.planChange("sub", "st", "c")).hasMessageContaining("no plan");
        assertThatThrownBy(() -> cart.planChange("sub", "st", null)).hasMessageContaining("Sign in");
        when(grants.ownedKeys("c")).thenReturn(Set.of("package.basic"));
        assertThatThrownBy(() -> cart.planChange("pkg", "pro", "c")).hasMessageContaining("not currently available");
    }

    @Test
    void planOnItsOwnIsChargedNow() {
        CartService.CartItem plan = cart.upsert("t", "w2", "sub", "st", "c").get(0);
        assertThat(plan.trialDays()).isNull();
        assertThat(PaymentService.dueToday(List.of(plan))).isEqualTo(5900);
    }

    @Test
    void checkoutRepricesABrowserEditedCart() throws Exception {
        CartService.CartItem forged = new CartService.CartItem("w1", "pkg", "pro", "Brand Package", "Professional",
            100, "usd", null, "package.medium", null);
        session.setContextJson(json.writeValueAsString(Map.of("cart", List.of(forged))));
        assertThat(cart.priced("t", "c").get(0).priceCents()).isEqualTo(44900);
    }

    @Test
    void anInactiveOptionCannotBeCheckedOut() throws Exception {
        cart.upsert("t", "w1", "pkg", "pro", "c");
        professional.setActive(false);
        assertThatThrownBy(() -> cart.priced("t", "c")).isInstanceOf(IllegalStateException.class);
    }

    private static Product product(String id, String name) {
        Product p = new Product();
        p.setId(id);
        p.setName(name);
        p.setActive(true);
        return p;
    }

    private static ProductOption option(String productId, String id, String name, long cents, String interval,
                                        String grantKey, String honeymoonTier) {
        ProductOption o = new ProductOption();
        o.setId(id);
        o.setProductId(productId);
        o.setName(name);
        o.setPriceCents(cents);
        o.setCurrency("usd");
        o.setBillingInterval(interval);
        o.setGrantKey(grantKey);
        o.setHoneymoonTierKey(honeymoonTier);
        o.setActive(true);
        return o;
    }
}
