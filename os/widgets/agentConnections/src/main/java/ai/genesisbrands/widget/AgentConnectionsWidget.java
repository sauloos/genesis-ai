package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

/**
 * Lets a signed-in client manage their own connector keys (gbc_…) for the
 * MCP + REST agent connectors. Keys are issued and revoked against
 * {@code /api/client/connector-keys}. Also shows the MCP and REST base URLs
 * so the client can wire them straight into their own tooling.
 * <p>
 * No config options and no flow outcomes — this is an informational/management
 * widget only, not a step in a guided flow.
 */
@Component
public class AgentConnectionsWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "agentConnections";
    }

    @Override
    public String displayName() {
        return "Connections";
    }

    @Override
    public String description() {
        return "Lets a signed-in client generate and revoke connector keys for the MCP and REST agent APIs, and shows the endpoint URLs.";
    }
}
