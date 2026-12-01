# Questionnaire revamp: as built (2026-12-01)

Source: the founder-approved audit and mockup of the discovery questionnaire. Everything lives in
the core pluggable widget `os/widgets/questionnaire` (descriptor, `static/widgets/questionnaire/`
module, its own controllers). No host page, `flow-runtime.html` or `loader.js` change. The target
flow is `/live/get-started`; `/live/discovery` is retired.

## Slices

1. **Reliability and accessibility.** Save failures are visible with retry, Back keeps edits,
   focus moves to the question, `aria-pressed` with a tick, focus ring, 44px targets, sticky
   mobile footer.
2. **Re-skin.** v2 tokens (type scale, spacing, radii, `--theme-focus-ring`), accent progress,
   flat inside the page card, no dead gaps. Only `--theme-*` tokens; `--theme-accent` falls back to
   the primary text colour on themes that do not define it.
3. **Orientation.** Parts are derived from the questionnaire's `sectionsJson` (never hardcoded).
   A section may carry `minutes`; otherwise it is estimated from its question types. A container
   query shows a parts rail with minutes on a wide widget and a segmented bar with "Part N of M"
   on a narrow one. Finished parts can be reopened. "Needed" and "Optional" are words.
4. **Start, Welcome back, Review, Finished.** The response is created when the visitor presses
   Begin, never on mount. A returning visitor sees where they are with Continue, Review answers
   and Start again (two-step). Review lists each part with Edit and flags blank optional
   questions. The finished screen says what happens next.
   Config keys (all in `QuestionnaireWidget.configOptions()`): `intro` (false, or JSON
   `{eyebrow,title,lede,bullets[],begin,resumeTitle}`), `reviewBeforeSubmit`, `finished` (false to
   advance at once, or JSON `{title,lede,nextTitle,next[],button}`), `readBack`, `help`.
   Simulate mode still creates its response with `?simulated=true`, only on Begin.
5. **Part read-backs.** After each part (except the last, which goes to review or submit) the
   client's own words are said back with a "Change it" link into the part and a preview of the
   next part. **Built from templates over the client's own answers, no model calls, zero AI
   cost.** A section may carry a `reflect` template filled with `{signal.key}` placeholders; when
   one is missing, up to three of the part's short answers are quoted back as given; with nothing
   honest to say the screen is skipped. Wording stays in the seed, not the widget.
6. **"Need a hand?" help drawer.** Through the host `ctx.panel`, with a `questionnaire.help` event
   on `ctx.bus`. Content comes from the new core SPI `QuestionHelpProvider` (os/runtime), whose
   default serves the question's `helpText` plus an optional `example` string read from the
   question's `configJson`. A tenant replaces it by declaring its own bean. Served by the widget's
   own read-only endpoint `GET /api/public/questionnaire/questions/{id}/help`, which answers
   for any questionnaire that is not a draft (the live instrument is ARCHIVED yet still served) and
   never touches an answer.

## Decisions

- **Template read-backs, not a model.** No cost, no latency, nothing invented about the client.
- **No AI chat in help.** The drawer is static guidance only. TODO: a free-text "ask about this
  question" box (rate limited, anonymous-safe), and for signed-in clients opening `consultantDock`
  through the existing `consultant.open` bus topic with the question as the prefill.
- **Slice 7 (email me a link) deferred.** It needs an identity decision (does discovery stay
  anonymous?). Resume works per browser through the flow-session token until then.
- Seed (`deploy/seed-purpose-playbook-questionnaire.py`) adds `minutes` per part and fixes the
  "Thirty seconds" intro line. It was not run; applying it to prod needs approval. No `reflect`
  templates are seeded yet (they need the signal keys the founder wants echoed); the quoted
  fallback covers every part meanwhile.
- `deploy/seed-discovery-flow.py` refuses to run without `--recreate-retired`.
- Known: `ApplicationYamlLoadsTest` fails when the checkout lives under a `.claude/` path (it
  skips those paths and finds no files); unrelated to this work.
