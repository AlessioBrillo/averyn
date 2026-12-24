# ADR-0038: A person deletes their own sign-in with the account, with their own token

- **Status:** accepted
- **Date:** 2026-12-24
- **Deciders:** @AlessioBrillo
- **Supersedes in part:** [ADR-0017](0017-data-deletion-and-retention.md) ("Averyn deletes its own data only")

## Context and problem

Deleting an account removed the data of Averyn and left the sign-in, with its email, at the identity provider. ADR-0017 chose that on purpose: the backend would have needed an administrator credential, and would have been bound to one provider. The store asks that deleting an account deletes the account, and the privacy notice could not say how the email is removed (issue [#274](https://github.com/AlessioBrillo/averyn/issues/274)).

Tried on the bundled Zitadel (4.21): a person can delete their own user with their own token, and nobody else's, if the token was asked for with an extra scope **and** the person has the role `ORG_USER_SELF_MANAGER`. Zitadel gives that role to nobody by default, not even to who signs up alone.

## Options considered

1. **The backend deletes the user with a service account.** Simple, but a flaw in the backend would then reach every sign-in. It is what ADR-0017 refused.
2. **A request by email, handled by the operator.** No code; every deletion is manual work with a deadline.
3. **The person's own token, and a small service next to the identity provider that gives the role** (chosen).

## Decision

**Option 3.**

- `GET /v1/client-config` says whether and how the sign-in can be deleted (`identityDeletion`: an address and a scope). It is configuration, not knowledge of Zitadel: another provider can offer the same, or nothing, and then the apps say that the sign-in stays. Server and clients ignore an address that is not on the origin of the issuer, because it receives a token.
- The person signs in once more to confirm. Only that token has the extra scope; it is used for the two deletions and never stored. If another person comes back from the sign-in, nothing is deleted.
- The data of Averyn goes first, the sign-in second. A failure in between is told and can be repeated.
- `idp-roles`, a container of the stack that shares the bootstrap token with `idp-init`, gives the role to each new person once a minute. The backend never sees that token.

## Consequences

- Good: the email is gone with the account; the backend still holds no credential of the identity provider.
- Good: with the sign-in gone, the same person can sign up again and start a new account. The old `users` row stays flagged, with a subject that no longer exists.
- Cost: one more container, and a second reader of the bootstrap token. That token is an administrator of the identity provider: whoever controls the host has it already.
- Cost: who signs up and deletes within the same minute has to try again.
- iOS keeps the old behaviour until its milestone.

## Revisit when

The identity provider gives the role by itself, or offers a standard way for a person to delete their own user.
