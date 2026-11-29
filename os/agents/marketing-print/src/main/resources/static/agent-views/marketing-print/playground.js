import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'marketing-print',
    hints: {
      placeholder: "What is it promoting? The offer, the date, the audience, where it will be seen…",
      examples: ["Flyer for our spring open day, Saturday 12 April, free coffee", "A5 menu: 6 breakfast dishes with prices", "Postcard thanking customers, 10% off next visit"],
    },
  });
}
