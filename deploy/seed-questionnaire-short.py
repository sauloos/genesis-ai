#!/usr/bin/env python3
"""Seed the Brand Discovery — Express questionnaire: a 28-question condensed version
of the full 131-question Purpose Playbook discovery instrument.

Compression rationale
---------------------
The full questionnaire collects every signal in purpose-playbook-signals.yaml, including
probing follow-ups, repeat groups (3 personas, 5 competitors, 3 admired brands, 7
vision-board details, 8 visual pairs), and enrichment signals. This express version
captures the minimum viable signal set that lets the Purpose Playbook agent derive a
complete brand identity, structured around the same signalKeys so the same agent runs
unchanged.

What was cut and why
  * Probing follow-ups — persona ageBand/location, competitor URLs, admired-brand URLs,
    inner-circle names. The AI infers these from the primary narrative.
  * Repeat groups compressed — one persona (not three), one competitor (not three to five),
    one admired brand (not three). The confidence map will note gaps; the signal floor is met.
  * Device signals dropped — belief.cause.call/utilize/solution/execute, belief.now,
    belief.firstStep, belief.growthGoal, belief.leadingPosition. The agent derives from
    origin + loss + aspire, which are richer.
  * Operational questions cut — setup.teamSize (inferred from stage and sector), setup.publicFace
    (nice-to-have persona flag), belong.lineOfCircle (overlaps uniqueReason), belong.buyerIsUser
    and buyer.role/risk (B2B nuance, follow-up visit).
  * Visual depth cut — 7 sliders → 2 (era, mood are the highest-signal axes), 8 image pairs
    → 0 (sliders + palette capture the territory), 3 admired brands → 1, placements/mustKeep
    cut (strategy artefact, low brand-identity signal).
  * Enrichment cut — generations, touchpoints, sdgs, visionBoardPicks/Detail, giveBack,
    accreditation. All optional in the signals contract; the agent notes their absence.
  * Reflect-back section cut — synthesis questions require prior answers to be live-rendered,
    which adds friction in an already-short flow; the agent reads the raw signals directly.

What must NOT be cut (from completeness_rule strategic-risk list)
  * belief.loss — brand has a capability, not a purpose if absent
  * best.ladder.* — no articulable value proposition to position against
  * belong.failedAlternatives — audience pain assumed, not evidenced

Same signalKeys as the full questionnaire. The same Purpose Playbook agent processes
either version. Gaps from omitted signals appear in the confidence map as expected.

Usage:
    ADMIN_USER=genesis ADMIN_PASS=... GENESIS_API_KEY=... \\
        python3 deploy/seed-questionnaire-short.py --base http://localhost:8099 [--live] [--replace]

Flags:
    --base URL   Base URL of the app (default http://localhost:8099)
    --live       Publish the questionnaire after creation
    --replace    Delete and recreate if title already exists

Idempotent: a questionnaire with this title already present is left alone and reported,
unless --replace is passed.
"""

import base64
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

TITLE = "Brand Discovery — Express"
DESCRIPTION = ("Six short acts, 34 questions. No design words needed. "
               "We turn what you say into your complete brand identity.")

# ── Argument parsing ──────────────────────────────────────────────────────────

ARGS = sys.argv[1:]
FLAGS = {a for a in ARGS if a.startswith("--")}

BASE = "http://localhost:8099"
for i, a in enumerate(ARGS):
    if a == "--base" and i + 1 < len(ARGS):
        BASE = ARGS[i + 1]
    elif a.startswith("--base="):
        BASE = a.split("=", 1)[1]
# Also accept a bare positional URL as the first non-flag arg (like the full questionnaire)
positional = [a for a in ARGS if not a.startswith("--")]
if positional:
    BASE = positional[0]
BASE = BASE.rstrip("/")

REPLACE = "--replace" in FLAGS
LIVE = "--live" in FLAGS

ADMIN_USER = os.environ.get("ADMIN_USER", "genesis")
ADMIN_PASS = os.environ.get("ADMIN_PASS")
if not ADMIN_PASS:
    sys.exit("ADMIN_PASS is not set")
AUTH = "Basic " + base64.b64encode(f"{ADMIN_USER}:{ADMIN_PASS}".encode()).decode()
KEY = os.environ.get("GENESIS_API_KEY")
if not KEY:
    sys.exit("GENESIS_API_KEY is not set")

HEADERS = {"Authorization": AUTH, "X-Api-Key": KEY, "Content-Type": "application/json"}
API = BASE + "/api/questionnaires"

REPO = pathlib.Path(__file__).resolve().parent.parent
KIT_PATH = REPO / "brands/look-kit/src/main/resources/static/look-kit/catalogue.json"


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(API + path, data=data, headers=HEADERS, method=method)
    try:
        with urllib.request.urlopen(req) as response:
            raw = response.read()
    except urllib.error.HTTPError as err:
        sys.exit(f"{method} {path} failed: {err.code} {err.read().decode(errors='replace')}")
    return json.loads(raw) if raw else None


# ── Look-kit ──────────────────────────────────────────────────────────────────

if not KIT_PATH.exists():
    sys.exit(f"Look-kit catalogue not found at {KIT_PATH}")
KIT = json.loads(KIT_PATH.read_text())
PALETTE_OPTIONS = [{"value": p["value"], "label": p["label"], "note": p.get("note"),
                    "colors": p["colors"]} for p in KIT["palettes"]]
SPECIMEN_OPTIONS = [{"value": t["value"], "label": t["label"], "fontFamily": t["fontFamily"],
                     "sampleText": t["sampleText"], "fallbackText": t["fallbackText"]}
                    for t in KIT["typeSpecimens"]]


# ── Sections ──────────────────────────────────────────────────────────────────

SECTIONS = [
    {"key": "setup",   "minutes": 2, "title": "Identity",
     "intent": "Who you are and where to find you. Two minutes."},
    {"key": "purpose", "minutes": 6, "title": "Purpose",
     "intent": "Why this business exists, where it's going, and what you won't trade away."},
    {"key": "audience","minutes": 4, "title": "Audience",
     "intent": "Who it's for and what already failed them."},
    {"key": "best",    "minutes": 3, "title": "What you offer",
     "intent": "The claim, assembled — and what makes you the only ones."},
    {"key": "look",    "minutes": 3, "title": "Look and feel",
     "intent": "No design words needed. Just point at what you prefer."},
    {"key": "beyond",  "minutes": 2, "title": "Beyond",
     "intent": "What this stands for, long after the work is done."},
]


# ── Option banks ──────────────────────────────────────────────────────────────

VALUE_BANK = [
    "honest", "brave", "generous", "careful", "curious", "warm", "direct", "patient",
    "playful", "rigorous", "loyal", "fair", "humble", "ambitious", "calm", "bold",
    "kind", "resourceful", "precise", "open", "reliable", "irreverent", "thoughtful",
    "tenacious", "practical", "optimistic", "disciplined", "welcoming", "independent",
    "collaborative", "protective", "restless", "straight-talking", "gentle",
    "uncompromising", "down-to-earth",
]


# ── Helper constructors ───────────────────────────────────────────────────────

def q(type, prompt, signal, section, step=None, help=None, required=True,
      voice=False, config=None, when=None):
    """One question. `signal` must match a signal_key in purpose-playbook-signals.yaml."""
    return {
        "type": type,
        "prompt": prompt,
        "helpText": help,
        "required": required,
        "allowVoice": voice,
        "configJson": json.dumps(config) if config else None,
        "signalKey": signal,
        "sectionKey": section,
        "stepKey": step,
        "conditionExpr": when,
    }


def text(placeholder, max_length=None):
    config = {"placeholder": placeholder}
    if max_length:
        config["maxLength"] = max_length
    return config


def choices(options):
    # The stored value stays as written (conditions and agents read it); the label shown
    # to the client is in sentence case.
    return {"options": [{"value": o, "label": o[:1].upper() + o[1:]} for o in options]}


def slider(low, high, spectrum=None):
    spectra = KIT.get("spectra", {})
    config = {"min": 1, "max": 5, "step": 1, "minLabel": low, "maxLabel": high}
    colours = spectra.get(spectrum) if spectrum else None
    if colours:
        config["trackColors"] = colours
    return config


QUESTIONS = []


# ── Act 0 — Identity ─────────────────────────────────────────────────────────
# 8 questions: business name, legal name, one-liner, descriptor, name versions, sector,
# stage, website.
# Dropped from full: respondent, nameMeaning, publicFace, teamSize.
# Rationale: name meaning and team size are low-priority signals; respondent is a
# formality; the AI derives what it needs from origin and oneLiner.

QUESTIONS += [
    q("SHORT_TEXT", "What's the business called?",
      "setup.businessName", "setup", "s-name",
      config=text("e.g. Willow & Rye")),

    q("SHORT_TEXT", "Is the business registered under a different name?",
      "setup.legalName", "setup", "s-name", required=False,
      help="Only if it's different, for example 'Hearth Bakery Ltd'. We use it on invoices, "
           "never on your logo or products. You can change it later in your account.",
      config=text("e.g. Willow & Rye Ltd", 160)),

    q("SHORT_TEXT", "In one sentence, as you'd say it to a stranger — what do you do?",
      "setup.oneLiner", "setup", "s-name",
      help="We'll set this in four different typefaces so you judge type with your own words.",
      config=text("We make the thing people come back for.", 240)),

    q("SHORT_TEXT", "What do you do, in two or three words?",
      "setup.descriptor", "setup", "s-name", required=False,
      help="How you'd finish \"Hearth is a …\" on a sign. We'll suggest a few and "
           "recommend one; you choose.",
      config=text("e.g. Bakery", 60)),

    q("SHORT_TEXT",
      "Any other versions of the name you use, or would happily use?",
      "setup.nameVersions", "setup", "s-name", required=False,
      help="A shorter one, or one that says what you do — for example 'Hearth' and "
           "'Hearth Bakery'. Leave out Ltd or LLC. We'll suggest some too.",
      config=text("Hearth · Hearth Bakery", 240)),

    q("SHORT_TEXT", "Which sector are you in?",
      "setup.sector", "setup", "s-shape",
      config=text("e.g. Independent bakery")),

    q("SINGLE_SELECT", "Where are you up to?",
      "setup.stage", "setup", "s-shape",
      config=choices(["pre-launch", "trading under a year", "one to three years",
                      "three to ten years", "ten years or more"])),

    q("URL", "Do you have a website or a social profile we can look at?",
      "setup.website", "setup", "s-web", required=False,
      help="We'll read it ourselves rather than ask you to describe it.",
      config=text("https://…")),
]


# ── Act 1 — Purpose ───────────────────────────────────────────────────────────
# 6 questions: origin, loss, aspire, valueChips, valueRanked, neverWords.
# Dropped from full: cause.call/utilize/solution/execute (derivation devices), now,
# firstStep, growthGoal, leadingPosition, valueCost.
# Rationale: origin + loss + aspire together supply the narrative the full CAUSE
# block encodes; valueCost is the single highest-value Belief signal in the full
# version but adds friction in an express flow — the ranked values + neverWords carry
# the constraint load.

QUESTIONS += [
    q("LONG_TEXT",
      "Why does this business exist — what made you start it, or take it on?",
      "belief.origin", "purpose", "b-origin", voice=True,
      help="However it actually happened. The boring version is usually the true one."),

    q("LONG_TEXT", "What would be lost if your business disappeared tomorrow?",
      "belief.loss", "purpose", "b-loss",
      help="Not what you'd lose — what the world would lose."),

    q("LONG_TEXT", "Where do you aspire to be — in five years, in ten?",
      "belief.aspire", "purpose", "b-arc",
      help="Dream with a deadline if you can. A vision without a date is a wish."),

    q("CHIP_PICK", "Which of these feel like you? Pick five.",
      "belief.valueChips", "purpose", "b-chips",
      help="If your word isn't here, add it — this list is a prompt, not a vocabulary.",
      config={"maxSelect": 5, "addPlaceholder": "Add your own word…", "bank": VALUE_BANK}),

    q("RANKING", "Now put your top three in order.",
      "belief.valueRanked", "purpose", "b-rank",
      help="Tap them in order, most important first.",
      config={"sourceSignal": "belief.valueChips", "pick": 3}),

    q("SHORT_TEXT", "Three words you'd never want used about your brand.",
      "belief.neverWords", "purpose", "b-never",
      help="We carry these forward as a veto on everything we make.",
      config=text("cheap, corporate, pushy")),
]


# ── Act 2 — Audience ──────────────────────────────────────────────────────────
# 4 questions: persona story, decision driver, failed alternatives, unique reason.
# Dropped from full: segmentCount and 2nd/3rd persona blocks, ageBand, location,
# customerQuote, generations, innerCircle (5 questions), lineOfCircle, buyerIsUser,
# buyer.role/risk, touchpoints.
# Rationale: the persona story is the single richest signal in the Belong act — the
# agent derives all five canonical persona fields from it. Failed alternatives is one
# of the three strategic-risk gaps that must never be missing.

QUESTIONS += [
    q("LONG_TEXT",
      "Picture your favourite customer. Tell me about them — who they are, "
      "what they're trying to do, and what drives them mad.",
      "belong.persona[0].story", "audience", "g-persona", voice=True,
      help="One real person is worth more than a category. "
           "We'll turn this into a full persona — you don't need to fill in boxes."),

    q("SINGLE_SELECT", "When they choose someone like you, what decides it?",
      "belong.persona[0].decisionDriver", "audience", "g-persona",
      config=choices(["price", "trust", "speed", "status", "referral"])),

    q("LONG_TEXT",
      "What do they usually try before they find you, and why does it fail them?",
      "belong.failedAlternatives", "audience", "g-fail",
      help="The thing they tried that didn't work is where your brand starts."),

    q("LONG_TEXT", "Why should they pick you over someone who does the same thing?",
      "belong.uniqueReason", "audience", "g-reason"),
]


# ── Act 3 — What you offer ────────────────────────────────────────────────────
# 7 questions: six-blank value proposition ladder + usp.
# Dropped from full: best.hero, best.villain, best.failureStory, best.victory,
# 3–5 competitors (all 4 fields each), best.misconception.
# Rationale: the ladder is one of the three strategic-risk signals — present in full.
# The usp is a single required signal (best.usp). The villain can be inferred from
# failedAlternatives. Competitors and failure story are high-value enrichment signals
# the agent notes as thin in the confidence map.

QUESTIONS += [
    q("SHORT_TEXT", "Our…",
      "best.ladder.offer", "best", "d-ladder",
      help="One sentence, six blanks. Don't polish it — we'll do that.",
      config=text("e.g. bakery")),
    q("SHORT_TEXT", "…solves…",
      "best.ladder.problem", "best", "d-ladder",
      config=text("e.g. the lack of good bread nearby")),
    q("SHORT_TEXT", "…for…",
      "best.ladder.audience", "best", "d-ladder",
      config=text("e.g. busy local families")),
    q("SHORT_TEXT", "…using…",
      "best.ladder.method", "best", "d-ladder",
      config=text("e.g. slow-fermented loaves baked daily")),
    q("SHORT_TEXT", "…which gets them…",
      "best.ladder.result", "best", "d-ladder",
      config=text("e.g. a loaf they look forward to")),
    q("SHORT_TEXT", "…in…",
      "best.ladder.timeframe", "best", "d-ladder",
      config=text("e.g. every morning by 7am")),

    q("SHORT_TEXT", "Finish this: we're the only ones who…",
      "best.usp", "best", "d-usp"),
]


# ── Act 4 — Look and feel ─────────────────────────────────────────────────────
# 9 questions: 2 sliders, palette like/dislike, one admired brand (name + why), current
# logo upload + what to do with it + how they feel about it.
# Dropped from full: 5 more sliders, 8 forced-choice image pairs, typeSpecimen,
# existingAssets, 2 more admired brands,
# placements, mustKeep.
# Rationale: era + mood together define the visual territory sufficiently for an
# express run. Palette like/dislike are the two highest-signal palette choices (dislike
# bounds the entire territory in one tap). One admired brand still transfers taste
# without the full three-brand spectrum. Typeface specimen and placements are valuable
# for the visual-identity and strategy sections but not strictly required for brand
# archetype and positioning.

QUESTIONS += [
    q("SLIDER", "Does it lean classic, or contemporary?",
      "look.slider.era", "look", "l-slide",
      help="Four questions. Go on instinct — there's no right answer.",
      config=slider("Classic", "Contemporary")),

    q("SLIDER", "Playful, or serious?",
      "look.slider.mood", "look", "l-slide",
      config=slider("Playful", "Serious")),

    q("PALETTE_CHOICE",
      "Two colour palettes you'd be happy to live with for the next ten years.",
      "look.palette.like", "look", "l-palette",
      config={"columns": 3, "maxSelect": 2, "options": PALETTE_OPTIONS}),

    q("PALETTE_CHOICE", "And one you'd hate.",
      "look.palette.dislike", "look", "l-palette-no",
      help="This one matters more than the two you liked — it rules out a whole territory "
           "in one tap.",
      config={"columns": 3, "maxSelect": 1, "options": PALETTE_OPTIONS}),

    q("SHORT_TEXT", "Name a brand you admire — in any sector.",
      "look.admired[0].name", "look", "l-admired",
      help="We're reading what you're drawn to, not planning to copy anyone — "
           "none of this will show up in your brand.",
      config=text("Any brand, any sector")),

    q("LONG_TEXT", "What is it about them?",
      "look.admired[0].why", "look", "l-admired",
      help="The feeling, not the logo."),

    q("FILE_UPLOAD", "Got a logo already? Drop it in — any format.",
      "look.currentLogo", "look", "l-logo", required=False,
      help="AI, EPS, PDF, PNG, a photo of a sign — whatever you have.",
      config={"accept": "", "maxFiles": 6, "cta": "Click to choose your logo files"}),
]

# On their own screen: the condition can only be evaluated once the upload has been saved,
# which happens when the client leaves the screen above.
QUESTIONS += [
    q("SINGLE_SELECT", "And what should we do with it?", "look.logoIntent", "look",
      "l-logo-intent", when="look.currentLogo is present",
      help="This tells us where your centre of gravity is — we'll still show you all three "
           "directions.",
      config=choices(["keep it", "evolve it", "start fresh", "not sure"])),

    q("LONG_TEXT", "How do you feel about it? What do you like, and what bothers you?",
      "look.currentLogoFeelings", "look", "l-logo-intent", when="look.currentLogo is present",
      required=False, voice=True,
      help="A line or two is plenty: where it came from, what you'd never lose, what never felt right.",
      config=text("We love the leaf, but the lettering always felt dated")),
]


# ── Act 5 — Beyond ────────────────────────────────────────────────────────────
# 1 question: legacy.
# Dropped from full: sdgs, visionBoardPicks, visionBoardDetail (×7), giveBack,
# accreditation.
# Rationale: legacy is the single highest-signal Beyond question (24/24 developed
# playbooks include it). The SDGs and vision board are enrichment that the agent
# can omit with a confidence note. The legacy statement also feeds belief.mission,
# so it doubles as a cross-pillar check.

QUESTIONS += [
    q("LONG_TEXT",
      "In ten years, what do you want people to say about you when you're not in the room?",
      "beyond.legacy", "beyond", "y-legacy"),
]


# ── Seed ─────────────────────────────────────────────────────────────────────

def main():
    existing = next((item for item in (call("GET", "") or []) if item["title"] == TITLE), None)
    if existing:
        if not REPLACE:
            print(f"Already present: \"{TITLE}\" ({existing['id']}) — nothing to do.")
            print("Pass --replace to delete and rebuild it (this deletes its responses too).")
            return
        print(f"Replacing \"{TITLE}\" ({existing['id']})…")
        call("DELETE", f"/{existing['id']}")

    questionnaire = call("POST", "", {"title": TITLE, "description": DESCRIPTION})
    qid = questionnaire["id"]
    call("PUT", f"/{qid}", {"title": TITLE, "description": DESCRIPTION,
                            "sectionsJson": json.dumps(SECTIONS)})
    print(f"Created {qid} with {len(SECTIONS)} sections.")

    for question in QUESTIONS:
        call("POST", f"/{qid}/questions", question)
    print(f"Added {len(QUESTIONS)} questions.")

    report = call("GET", f"/{qid}/validation")
    if report["ready"]:
        print("Validation: publish-ready, no issues.")
    else:
        print("Validation: NOT publish-ready:")
        for issue in report["issues"]:
            print(f"  - {issue}")
        if not LIVE:
            # Still print the preview link even if not ready
            pass

    if LIVE:
        call("POST", f"/{qid}/publish", {})
        print("Published (live).")
    else:
        print()
        print("Left unpublished. To publish:")
        print(f"  curl -X POST {BASE}/api/questionnaires/{qid}/publish \\")
        print("    -H 'Content-Type: application/json' -H \"X-Api-Key: $GENESIS_API_KEY\" \\")
        print("    -u \"$ADMIN_USER:$ADMIN_PASS\" -d '{}'")

    print()
    print("To walk it in the admin preview:")
    print(f"  {BASE}/dashboard/widget-preview?type=questionnaire"
          f"&config=%7B%22questionnaireId%22%3A%22{qid}%22%7D")


if __name__ == "__main__":
    main()
