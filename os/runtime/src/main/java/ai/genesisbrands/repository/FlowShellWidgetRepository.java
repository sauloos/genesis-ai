package ai.genesisbrands.repository;

import ai.genesisbrands.model.FlowShellWidget;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FlowShellWidgetRepository extends JpaRepository<FlowShellWidget, String> {
    List<FlowShellWidget> findByPageFlowIdOrderByOrderInSlotAsc(String pageFlowId);
    void deleteByPageFlowId(String pageFlowId);
}
