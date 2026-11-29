import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'merch-graphics',
    hints: {
      placeholder: "What is it going on and who wears or uses it? Team, event, customers…",
      examples: ["Team tee front: small left-chest logo", "Hoodie back with our tagline", "Round sticker for packaging"],
    },
  });
}
