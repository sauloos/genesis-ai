import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'brand-pattern',
    hints: {
      placeholder: "What should the visual language feel like? Where will the pattern and icons be used?",
      examples: ["A subtle pattern for tissue paper and slide backgrounds", "Icon set for our 6 services: delivery, catering, events, gifts, coffee, pastry", "Graphic elements: arrows, dividers, badges"],
    },
  });
}
