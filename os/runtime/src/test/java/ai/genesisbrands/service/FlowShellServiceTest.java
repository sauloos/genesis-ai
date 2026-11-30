package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowShellWidget;
import ai.genesisbrands.model.PageFlow;
import ai.genesisbrands.repository.FlowShellWidgetRepository;
import ai.genesisbrands.repository.PageFlowRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FlowShellServiceTest {

    @Mock private FlowShellWidgetRepository repo;
    @Mock private PageFlowRepository flowRepo;
    @Mock private PageWidgetService pageWidgetService;

    private FlowShellService service() {
        return new FlowShellService(repo, flowRepo, pageWidgetService);
    }

    @Test
    void createAppendsAfterTheLastWidgetInTheSlot() {
        when(flowRepo.findById("f")).thenReturn(Optional.of(new PageFlow()));
        FlowShellWidget existing = new FlowShellWidget();
        existing.setSlotKey("header");
        existing.setOrderInSlot(2);
        when(repo.findByPageFlowIdOrderByOrderInSlotAsc("f")).thenReturn(List.of(existing));
        when(repo.save(any(FlowShellWidget.class))).thenAnswer(i -> i.getArgument(0));

        FlowShellWidget w = service().create("f", "header", "appHeader", "H", "{}");

        assertThat(w.getOrderInSlot()).isEqualTo(3);
        assertThat(w.getPageFlowId()).isEqualTo("f");
        assertThat(w.getId()).isNotBlank();
    }

    @Test
    void mainIsNotAShellSlot() {
        when(flowRepo.findById("f")).thenReturn(Optional.of(new PageFlow()));
        assertThatThrownBy(() -> service().create("f", "main", "appHeader", "", "{}"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownFlowIsNotFound() {
        when(flowRepo.findById("x")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service().create("x", "header", "appHeader", "", "{}"))
            .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void widgetConfigIsValidatedLikeAPageWidget() {
        when(flowRepo.findById("f")).thenReturn(Optional.of(new PageFlow()));
        doThrow(new IllegalArgumentException("Unknown config key")).when(pageWidgetService).validateConfig("appHeader", "{\"x\":1}");
        assertThatThrownBy(() -> service().create("f", "header", "appHeader", "", "{\"x\":1}"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aWidgetOfAnotherFlowIsNotFound() {
        FlowShellWidget w = new FlowShellWidget();
        w.setPageFlowId("other");
        when(repo.findById("w")).thenReturn(Optional.of(w));
        assertThatThrownBy(() -> service().delete("f", "w")).isInstanceOf(NoSuchElementException.class);
    }
}
