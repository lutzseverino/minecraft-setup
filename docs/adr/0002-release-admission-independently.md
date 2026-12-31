# Release admission independently from this repository

## Status

Accepted. The owner delegated the choice on 2026-12-30 for
[invitation-based admission](https://github.com/lutzseverino/homelab/issues/358).

## Context

Admission and the publisher's setup gate both decide whether a player can
continue at AuthMe's `LoginEvent`. Admission must act first so that a refused
player cannot receive a setup challenge.

## Decision

Keep `admission/` beside `publisher/` and release it independently using
`admission-v…` tags. Admission listens at `LOWEST` and the setup gate at
`HIGHEST`. Neither plugin requires the other.

The setup gate can ask Admission at runtime which player a pending invitation
code is for, so a new player can report their setup before the first join. This
issues no setup challenge, admits nobody and leaves the invitation pending. Only
Admission's own login consumes it. Without Admission the gate accepts only its
own codes.

Admission keeps the vanilla whitelist on and empty, even when startup fails.
After a failed start it stays enabled and refuses everyone, including
operators. AuthMe is a soft dependency so this also works when AuthMe is
missing. If AuthMe stops later, Admission refuses everyone too. Only AuthMe's
`RegisterEvent` identifies a new account for deletion if admission fails.

The behaviour follows the first deployment's
[invitations contract](https://github.com/lutzseverino/homelab/blob/d9bdcc5c8659d64a84583f0de7cbf059421cfdaf/game/contracts/invitations.json),
which changes there first.

## Consequences

Changes affecting event order can be reviewed together. Each plugin keeps its
own Paper API baseline, build and AuthMe adapter, so compatibility checks
must cover both adapters when AuthMe changes.

## Alternatives Considered

- StreamGuard is a separate streaming product. Access to a Minecraft server
  should be manageable independently of streaming.
- A new repository would separate changes to the same login sequence and
  duplicate repository maintenance.
