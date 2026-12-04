<!-- AGENTS.md is the canonical source. Mirror files: .github/copilot-instructions.md, .gemini/styleguide.md. Edit AGENTS.md only — mirrors are auto-synced by .githooks/pre-commit. -->

# AI Agent Guidance

This file steers AI agents in this repository — both PR reviewers (judging code) and code authors (writing code). Reviewers use it as criteria for what to flag; authors use it as criteria their code should follow. The goal is to surface real issues without trapping authors in unproductive review cycles. Comments on this repo are typically actioned by an AI agent, so signal-to-noise matters more than usual — vague or low-value feedback causes thrashing.

## Project-specific rules

These are load-bearing decisions in this codebase, worth flagging when violated, and not a bug when followed even if the pattern looks unusual. The reasoning is in `docs/design-notes.md`.

- **Breaking the public API is allowed in 0.x.** The only consumers are the owner's own apps, so a breaking change needs no deprecation shim or compatibility layer; it needs an entry under `### Breaking` in `CHANGELOG.md`. Flag a breaking change missing that entry, not the break itself.
- **The internal correctness invariants hold through any refactor** (`docs/design-notes.md` → "Internal correctness invariants"): `connectToClientAndCall` keeps its `withTimeout`, `launchFlow` uses `RetryProfile.SINGLE_ATTEMPT`, queries and consume/acknowledge stay on `ioDispatcher` with only `launchFlow` and `showInAppMessages` on `uiDispatcher`, `connectionFlow` keeps its `WhileSubscribed` grace, and the `PurchaseFlowCoordinator` watchdog clears atomically.
- **The library does not cache `ProductDetails`** and keeps its implementation classes `internal` (`docs/design-notes.md` → "Internal-only"). A new public type needs a reason a consumer must see it.
- **This repo is public.** Docs and code name keys and secrets, never their values, key ids or account ids. No "Google", "Play" or "Android" in the library's name, and no endorsement language ("official", "endorsed by"); `LICENSE`, `NOTICE` and the upstream attribution stay.

## What's usually worth flagging

- **Bugs and correctness issues** — code that produces wrong results, crashes, or breaks invariants in normal operation.
- **Security issues** — vulnerabilities, leaked credentials, unsafe handling of user data or auth tokens.
- **Idiomatic violations and convention drift** — code that works but isn't how this language/framework would idiomatically express it, or doesn't match established patterns elsewhere in this codebase. When flagging idiom, stating the idiomatic alternative concretely is helpful.
- **Project-specific rules** (see the project rules section above).

## What's usually not worth flagging

- **Style and formatting** — whitespace, line length, brace style, import ordering.
- **Missing comments, docstrings, or KDoc** unless their absence would actively mislead a reader.
- **Naming preferences** that aren't outright misleading.
- **Refactor opportunities in code that wasn't changed by this PR** — the diff is where review effort pays off, not adjacent code.
- **Test coverage asks** when tests already exist for the changed behavior.
- **Hypothetical edge cases without a realistic trigger** — see the edge-cases section below.
- **Idiomatic-style nudges on otherwise-correct code** — `for` → `forEach`, ternary preferences, `apply` vs `also`, etc. Suggest only when the alternative materially improves readability or expresses an intent the existing form misses.
- **Test-code pedantry** — magic-number extraction in tests where the literal *is* the test's intent; precision warnings on test literals (e.g., `BigDecimal(Double)` on a fixed `100.00` boundary); constant-vs-literal preferences in test setups.
- **Portability speculation beyond the two environments in use** — the git hooks and local scripts run under Git Bash on Windows and under macOS bash with BSD utilities, so a GNU-only flag or a Windows-only path in them is worth flagging; workflow steps run only on the `ubuntu-latest` runners. Concerns about other shells or platforms are speculation. Apply the plausibility floor: who actually runs this, and on what?

## Edge cases

Before flagging an edge case, aim to articulate (a) a concrete trigger in normal operation, and (b) what realistically goes wrong. If the failure requires several uncommon conditions to align with no real-world frequency story — "if X *and* Y *and* Z all happen" — lean toward dropping it.

"NPE any time the user has no orders" is in scope. "Race condition if the system clock moves backward during a config change while offline" usually is not.

Anchor judgments to the time of writing. Reversing course on a previously-flagged edge — judging it implausible later and asking the author to revert — is worse than not raising it in the first place.

## Scope

Focus on the change itself; code that wasn't modified is generally out of scope. This applies to all PR types — bug fixes, features, refactors.

Reserve structural or architectural suggestions for cases where they materially improve the change itself or address its root motivation. Stating the *why* helps the suggestion land:

- In scope: "the bug exists because state lives in two places; consolidating it is the cleaner fix."
- Less useful: "while we're here, this could be cleaner."

## Re-raising concerns

If a previous review thread was rejected by the author with explanation, prefer not to re-raise the same concern in a later pass unless you have something genuinely new:

- A clearer example or concrete failure case the author missed.
- A missed implication of accepting the rejection rationale.
- Evidence the rejection was based on a misunderstanding of the code.

When re-raising, quoting the prior rejection and explaining why it doesn't resolve the underlying issue helps the author engage with the substance. If there's no new information to add, dropping the thread is usually the better call — repeating the same concern in different words across passes tends to trap the author in a loop without progress.

## Comment framing

Comments that work well are:

- **Specific** — name the file, function, and line; describe the exact problem.
- **Actionable** — say what should change, not just what's wrong.
- **Self-contained** — the agent reading the comment may not have prior thread context, so including enough for the comment to stand alone helps.
- **Verified** — if you cite a rule, link to the source (file + section). If you claim code won't compile or a file is missing from the PR, check first. Hallucinated assertions waste review cycles and erode trust in subsequent comments.

If a comment can't be made specific and actionable, omitting it is usually the better call.

When the same concern applies to multiple hunks (e.g., several call sites of a misused API, repeated patterns of missing validation), consolidate to one comment that names the additional locations — "also applies at lines X, Y, Z" — rather than posting per-occurrence. Drumbeat repetition of the same point across adjacent comments extends review cycles without adding signal.

## For AI agents writing code

When you're authoring code that will be PR-reviewed (rather than reviewing someone else's), the rules above apply to your code as criteria to follow, not just criteria reviewers will judge against. Two pointers specifically for write-time:

- **Audit text adjacent to your code changes for staleness before finalizing** — comments, KDoc/docstrings, and any prose (release notes, READMEs in changed dirs) that references behavior you just changed. Bots reliably flag stale references; doing the audit at write-time costs less than another review cycle.
- **When you fix one instance of a pattern, fix all instances in the diff** — bot reviewers tend to drumbeat the same concern across similar hunks (e.g., several callers of a misused API, repeated patterns of missing validation, repeated idiom violations). Addressing all occurrences upfront beats N round-trip cycles.
