import { mountAssetPlayground } from '/agent-views/_shared/assetPlayground.js';

export async function mount(container, agent, ctx) {
  return mountAssetPlayground(container, {
    agentId: 'social-kit',
    hints: {
      placeholder: "Which network and what will the templates be used for? Announcements, quotes, offers…",
      examples: ["Instagram post template for weekly specials", "LinkedIn cover with our tagline", "Story template for event countdowns"],
    },
  });
}
