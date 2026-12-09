# 5broz — DESIGN.md

The look of 5broz, written down from the code as it stands (site `5broz-web`, app `5broz-tv`).
Read this before any visual change on the site, the phone/tablet app or the TV app.
Where the site and the app differ today, it says so under **Drift**: those are open decisions, not rules.

## What it is

A private film and series service for one family (at most 10 people), in Arabic, right to left.
Screens: phones (including the Galaxy Z Flip outside screen, small and nearly square), tablets,
Android TV (TCL, 10-foot, remote only) and the website (www.5broz.com).
Most surfaces are **Operate** (pick, play, download, settings): calm, consistent, scannable.
Only the home hero and a title's page lean toward **Experience**: the artwork leads.

## Colour

| Token | Value | Use |
|---|---|---|
| ink-950 | `#0a0a0b` | page (AMOLED mode on the app: pure black) |
| ink-900 | `#111113` | raised surfaces, sheets, dialogs |
| ink-800 | `#1a1a1d` | chips, inputs, quiet buttons |
| ink-700 | `#26262b` | borders on dark, pressed states |
| ink-600 | `#3a3a42` | dividers, disabled |
| paper | `#f4f1ea` | text and the main "play" pill (warm off-white, never pure white for text) |
| muted | site `#8a8a93` · app `#a9a9b2` | secondary text |
| gold | `#c8a96a` (hover `#d8bd84`) | the one accent: primary button, focus ring, "on" states |
| ready / good | `#7be39b` | «جاهز», «مدبلج عربي», finished downloads |
| warn | `#f2c46b` | in progress, low storage, amber counts |
| danger | site `#ff8a8d` · app `#e07a6b` | cinema recordings, failures, delete |

Rules
- One accent per screen. Gold marks the single most important action or the focused item; nothing else is gold.
- Status colours appear only as small text or chips on a 10% tint of themselves, never as large fills.
- The app lets each person pick an accent (gold, white, red, blue, purple, green, amber; white is the default). Design with "accent" in mind, not literally gold.

## Type

- Site: **Cairo** for everything; **Cormorant Garamond** only for the wordmark and large display moments.
- App: **IBM Plex Sans Arabic** for everything (one family, like Apple TV). Two weights in practice: regular and semibold.
- App scale (sp): 36 / 32 / 28 display · 24 / 21 headline · 20 / 16 / 14 title · 15 / 13 / 12 body · 14 / 12 / 11 label. Line height ~1.5–1.65 for Arabic body.
- Site most used: `text-sm` and `text-xs`; `text-[11px]` is the floor for chips. Nothing smaller than 11px/11sp.
- Numbers, sizes, codes and file names are Latin and must sit in an LTR isolate (`dir="ltr"` on the web, `⁦…⁩` in Kotlin) so «GB 4.7» never flips.

## Shape and space

- Pills (`rounded-full`) for actions and filter chips; `rounded-xl`/`2xl` (12–16px) for cards and sheets; `rounded-md` (6px) for small info chips.
- The player's windows use the frosted **glass pane**: radius 20, `rgba(20,21,25,.62)`, 0.5px white/20 border, 22px blur.
- Content max width 1600px. Bottom bar space on phones: content clears `bottom-24`; on the cover screen `bottom-20`.

## Actions

- Primary: gold pill, ink text, 600–700 weight. One per view.
- Play: paper pill with ink text («شغّل»).
- Ghost: white/8 fill with a white/16 inside line.
- Icon actions: 44px glass circles that name themselves on hover/focus.
- Touch targets at least 44px (48dp on the app).

## Focus (TV and keyboard)

- Every control is reachable by the remote. Focus = a 2px ink gap then a 2px accent ring that follows the element's radius, or a slight scale (1.03–1.08) on cards.
- A focused card never moves its neighbours. Focus never lands on something invisible.

## Motion

- The owner's rule: artwork is **still**. No looping or decorative motion (the popcorn and clapper art stay still and small).
- Motion only answers an action: open/close a sheet, a toast arriving, focus moving. 150–250ms, ease-out, transform and opacity only.
- Respect reduced motion: transitions off.
- Media starts fast: never hold the picture for an animation.

## Words

- Saudi dialect, short, plain verbs: «شغّل», «نزّل», «كمّل», «وقّف», «فضّي مساحة».
- Say what happened and what to do next; no apologies, no technical names (no "Debrid", no "addon cache" in user-facing text unless it is the source's name).
- Nothing is guessed: if the data doesn't say, say «غير مذكورة».

## Imagery

- Posters and backdrops lead; dark vignettes keep RTL text readable (stronger on the right).
- Empty states use the still popcorn/clapper art, small (64dp phone, 84–96dp TV), with one line of direction.

## Drift (open decisions, do not "fix" without asking)

1. Fonts: site Cairo + Cormorant, app IBM Plex Sans Arabic.
2. Muted text: site `#8a8a93`, app `#a9a9b2` (app is the more readable one).
3. Danger red: site `#ff8a8d`, app `#e07a6b`.
4. Accent: site always gold, app defaults to white and lets each person choose.
