import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'signage',
    hints: {
      placeholder: "Where will it stand? Event or venue, viewing distance, the single message…",
      examples: ["Roll-up banner for a trade show stand: what we do in 5 words", "A-frame outside the cafe: today's special", "Event backdrop for photos, logo repeat"],
    },
  });
}
