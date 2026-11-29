import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'stationery',
    hints: {
      placeholder: "Who is it for? Name, title, contact details, and the feel you want (formal, warm, bold)…",
      examples: ["Business card for Maya Chen, Founder, maya@harbourpine.com, +1 555 0100", "Letterhead for the London office, understated", "Notebook cover for the team offsite"],
    },
  });
}
