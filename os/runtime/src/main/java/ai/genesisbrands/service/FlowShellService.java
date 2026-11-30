package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowShellWidget;
import ai.genesisbrands.repository.FlowShellWidgetRepository;
import ai.genesisbrands.repository.PageFlowRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

/** Admin CRUD for a flow's shell widgets (header/nav/aside). Validation mirrors PageWidgetService. */
@Service
@RequiredArgsConstructor
public class FlowShellService {

    private final FlowShellWidgetRepository repo;
    private final PageFlowRepository flowRepo;
    private final PageWidgetService pageWidgetService;

    public List<FlowShellWidget> list(String flowId) {
        return repo.findByPageFlowIdOrderByOrderInSlotAsc(flowId);
    }

    public FlowShellWidget create(String flowId, String slotKey, String widgetType, String label, String configJson) {
        flowRepo.findById(flowId).orElseThrow(() -> new NoSuchElementException("PageFlow not found: " + flowId));
        validateSlot(slotKey);
        pageWidgetService.validateConfig(widgetType, configJson);
        int nextOrder = list(flowId).stream().filter(w -> w.getSlotKey().equals(slotKey))
            .mapToInt(FlowShellWidget::getOrderInSlot).max().orElse(-1) + 1;
        FlowShellWidget w = new FlowShellWidget();
        w.setId(UUID.randomUUID().toString());
        w.setPageFlowId(flowId);
        w.setSlotKey(slotKey);
        w.setOrderInSlot(nextOrder);
        w.setWidgetType(widgetType);
        w.setLabel(label);
        w.setConfigJson(configJson);
        return repo.save(w);
    }

    public FlowShellWidget update(String flowId, String id, String slotKey, int orderInSlot, String label, String configJson) {
        FlowShellWidget w = get(flowId, id);
        validateSlot(slotKey);
        pageWidgetService.validateConfig(w.getWidgetType(), configJson);
        w.setSlotKey(slotKey);
        w.setOrderInSlot(orderInSlot);
        w.setLabel(label);
        w.setConfigJson(configJson);
        w.setUpdatedAt(Instant.now());
        return repo.save(w);
    }

    public void delete(String flowId, String id) {
        repo.delete(get(flowId, id));
    }

    @Transactional
    public void deleteByFlow(String flowId) {
        repo.deleteByPageFlowId(flowId);
    }

    private FlowShellWidget get(String flowId, String id) {
        return repo.findById(id).filter(w -> w.getPageFlowId().equals(flowId))
            .orElseThrow(() -> new NoSuchElementException("Shell widget not found: " + id));
    }

    private void validateSlot(String slotKey) {
        if (!FlowShell.SLOTS.contains(slotKey)) {
            throw new IllegalArgumentException("A flow shell has only the slots header, nav and aside, not '" + slotKey + "'");
        }
    }
}
