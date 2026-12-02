/**
 * Simulate-mode data for the variant chooser: a realistic work item with every field each view reads
 * (mission, preview, a suggestion, a delivery time). Used by the admin preview and the flow editor,
 * so nothing here talks to the server.
 *
 * @param o.paid  true: the directions are the client's (no Preview tag); false: locked previews
 * @param o.chosen key of an already chosen direction, or null
 * @param o.essential true: only the chosen direction is theirs; the other two are locked with an offer
 */
export function simulateItem(o = {}) {
  const paid = !!o.paid;
  const chosen = o.chosen || null;
  const done = new Date();
  const started = new Date(done.getTime() - 14 * 60000);
  const roles = (pairs) => pairs.map(([name, hex, role]) => ({ name, hex, role }));
  const apps = [
    { kind: 'card', label: 'Business card', imageUrl: null },
    { kind: 'banner', label: 'Social banner', imageUrl: null },
    { kind: 'signature', label: 'Email signature', imageUrl: null },
  ];
  const defs = [
    {
      key: 'anchored', label: 'Anchored', descriptor: 'Builds on who you are today',
      tagline: 'Trusted. Proven. Yours.', font: 'Georgia',
      summary: 'Rooted in everything that already works: your reputation, your relationships, your way of doing things. Refined, not reinvented.',
      palette: ['#1a1a2e', '#16213e', '#0f3460', '#e94560', '#f5f5f5'],
      keeps: ['Your loyal client relationships', 'Your attention to detail', 'Your reputation for reliability'],
      letsGo: ['Outdated visual language', 'Over-explaining your process', 'Playing it too safe'],
      bet: 'Clients who already trust you will love you more, and new clients who value stability choose you first.',
      risk: 'It may feel familiar rather than fresh to people who do not know you yet.',
      mission: 'We make careful work for people who cannot afford surprises.',
      personality: 'Warm and steady',
      say: ['We will be there on the day.', 'Here is exactly what happens next.'],
      never: ['Disrupting the industry', 'Best in class'],
      colours: roles([['Midnight', '#1A1A2E', 'Primary'], ['Navy', '#16213E', 'Secondary'], ['Blue', '#0F3460', 'Secondary'], ['Coral', '#E94560', 'Accent'], ['Paper', '#F5F5F5', 'Background']]),
    },
    {
      key: 'evolved', label: 'Evolved', descriptor: 'A confident step forward',
      tagline: 'Familiar at heart. Sharper at every edge.', font: 'Montserrat',
      summary: 'You keep what made you great, but say it louder, show it bolder and reach people you have not reached yet.',
      palette: ['#2d2d2d', '#4a90d9', '#7bc9a0', '#f0c040', '#f8f8f8'],
      keeps: ['Your core positioning and values', 'Your best existing clients', 'Your creative approach'],
      letsGo: ['Visuals that have dated', 'Messaging that undersells', 'Hesitating before big decisions'],
      bet: 'You attract a wider audience without losing the people who already believe in you.',
      risk: 'The evolution has to feel intentional; a half step could read as inconsistent.',
      mission: 'We help good businesses look as good as they are.',
      personality: 'Confident and clear',
      say: ['Let us show you.', 'Plain prices, no small print.'],
      never: ['Synergy', 'Leverage your assets'],
      colours: roles([['Graphite', '#2D2D2D', 'Primary'], ['Sky', '#4A90D9', 'Secondary'], ['Mint', '#7BC9A0', 'Secondary'], ['Sun', '#F0C040', 'Accent'], ['Cloud', '#F8F8F8', 'Background']]),
    },
    {
      key: 'disruptive', label: 'Disruptive', descriptor: 'The boldest move in your category',
      tagline: 'The industry expected one thing. You delivered another.', font: 'Playfair Display',
      summary: 'A repositioning that challenges the conventions of your space, for the brand ready to own the conversation.',
      palette: ['#0a0a0a', '#ff4136', '#ff851b', '#ffdc00', '#ffffff'],
      keeps: ['Your ambition', 'Your point of view', 'Your appetite to lead'],
      letsGo: ['Category conventions', 'Modest language', 'Waiting for permission'],
      bet: 'You become the brand people talk about, the reference point your category is measured against.',
      risk: 'A bolder move takes longer to earn trust, so early messaging has to be airtight.',
      mission: 'We exist to make the old way look slow.',
      personality: 'Loud and certain',
      say: ['Nobody asked us to. We did it anyway.', 'This is the new standard.'],
      never: ['We are passionate about', 'Industry-leading'],
      colours: roles([['Ink', '#0A0A0A', 'Primary'], ['Signal', '#FF4136', 'Secondary'], ['Amber', '#FF851B', 'Secondary'], ['Lemon', '#FFDC00', 'Accent'], ['White', '#FFFFFF', 'Background']]),
    },
  ];
  const variants = defs.map(d => {
    const theirs = paid && (!o.essential || d.key === chosen);
    return {
      key: d.key, chosen: d.key === chosen, assets: [], versions: [], locked: !theirs,
      offer: theirs ? null : { priceLabel: 'Professional', priceCents: 0, currency: 'USD', url: '/live/subscribe' },
      preview: { purpose: d.mission, logoVersions: [], colourRoles: d.colours, voiceSay: d.say, voiceNever: d.never, applications: apps },
      decision: {
        label: d.label, descriptor: d.descriptor, tagline: d.tagline, headlineFont: d.font, summary: d.summary,
        palette: d.palette, keeps: d.keeps, letsGo: d.letsGo, bet: d.bet, risk: d.risk, previewUrl: null,
        mission: d.mission, personality: d.personality,
        suggested: d.key === 'evolved',
        suggestionReason: d.key === 'evolved' ? 'You said you want to grow without losing your regulars.' : null,
      },
    };
  });
  return {
    id: 'simulate', title: 'Sample Brand', unlocked: paid, inProgress: false, statusNote: null,
    completedAt: done.toISOString(), progress: { startedAt: started.toISOString(), steps: [], groups: [] },
    variants,
  };
}
