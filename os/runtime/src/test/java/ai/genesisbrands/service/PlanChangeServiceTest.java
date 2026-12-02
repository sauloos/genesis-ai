package ai.genesisbrands.service;

import ai.genesisbrands.model.Payment;
import ai.genesisbrands.model.ProductOption;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

class PlanChangeServiceTest {

    private final CartService cart = mock(CartService.class);
    private final PaymentService payments = mock(PaymentService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClientGrantsProvider> provider = mock(ObjectProvider.class);
    private final ClientGrantsProvider grants = mock(ClientGrantsProvider.class);
    private final PlanChangeService service = new PlanChangeService(cart, payments, provider);

    private static ProductOption plan(String name, String key, long cents) {
        ProductOption o = new ProductOption();
        o.setName(name);
        o.setGrantKey(key);
        o.setPriceCents(cents);
        o.setBillingInterval("month");
        return o;
    }

    @Test
    void movesTheSubscriptionThenEndsTheOldPlan() {
        ProductOption growth = plan("Growth", "plan.growth", 10900);
        ProductOption pro = plan("Pro", "plan.pro", 19900);
        CartService.CartItem item = new CartService.CartItem("plan-change", "sub", "p", "Subscription", "Pro",
            19900, "usd", "month", "plan.pro", 31);
        when(cart.planChange("sub", "p", "c")).thenReturn(new CartService.PlanChange(growth, pro, item, true));
        Payment paid = new Payment();
        paid.setAmountCents(4500);
        paid.setCurrency("usd");
        when(payments.changePlan("c", item, true)).thenReturn(paid);
        when(provider.getIfAvailable()).thenReturn(grants);

        PlanChangeService.Result r = service.change("c", "sub", "p");

        assertThat(r.toName()).isEqualTo("Pro");
        assertThat(r.chargedCents()).isEqualTo(4500);
        InOrder order = inOrder(payments, grants);
        order.verify(payments).changePlan("c", item, true);
        order.verify(grants).revoke("c", "plan.growth");
    }

    @Test
    void aRefusedChangeKeepsTheOldPlan() {
        ProductOption growth = plan("Growth", "plan.growth", 10900);
        CartService.CartItem item = new CartService.CartItem("plan-change", "sub", "p", "Subscription", "Pro",
            19900, "usd", "month", "plan.pro", 31);
        when(cart.planChange("sub", "p", "c")).thenReturn(new CartService.PlanChange(growth, growth, item, true));
        when(payments.changePlan(any(), any(), anyBoolean())).thenThrow(new IllegalStateException("declined"));
        when(provider.getIfAvailable()).thenReturn(grants);
        assertThatThrownBy(() -> service.change("c", "sub", "p")).hasMessage("declined");
        verifyNoInteractions(grants);
    }
}
