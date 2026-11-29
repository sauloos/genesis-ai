import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'office-templates',
    hints: {
      placeholder: "What will the template be used for? Pitch decks, client invoices, internal memos…",
      examples: ["Pitch deck title slide", "Invoice template with 3 sample lines and 30-day terms", "Email signature for the sales team"],
    },
  });
}
