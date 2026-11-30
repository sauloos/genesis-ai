package ai.genesisbrands.service;

import java.util.List;

/** SPI: a module that can tell a client what to do next. Beans are collected automatically. */
public interface ClientNextStepProvider {
    List<ClientNextStep> nextSteps(String clientUserId);
}
