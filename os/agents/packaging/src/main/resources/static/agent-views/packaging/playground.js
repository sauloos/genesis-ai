import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'packaging',
    hints: {
      placeholder: "What is the product? Name, variant, size, any details that must appear…",
      examples: ["Jar label: Wild Honey, 340g, raw and unfiltered", "Tissue paper with our logo repeat", "Thank-you card for online orders"],
    },
  });
}
