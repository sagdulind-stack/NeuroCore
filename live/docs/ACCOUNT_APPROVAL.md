# NeuroCore Live account approval and roles

## Owner approval mailbox

The configured registration-approval destination is:

- `damir.sagdulin@yandex.ru`

This is a contact destination, not proof of account ownership and not an authentication credential.

## Required registration flow

1. A user signs in through a supported identity provider (Yandex ID or Google, once the provider integration is configured).
2. The backend verifies the provider's identity token. The Android client must not trust an email address supplied by the user.
3. The backend creates a `PENDING` registration record and sends an email notification to the owner approval mailbox through a server-side mail provider.
4. The owner signs in again and reviews the same pending record in the app or a secure approval link.
5. The backend accepts one of: approve as `FRIEND`, approve as `ADMIN`, transfer `OWNER` through a separate high-assurance confirmation, or reject.
6. The backend stores the decision and revokes/updates sessions as appropriate.

Opening an email must never approve a registration by itself. Approval links must be short-lived, single-use, and bound to the exact registration record and authenticated owner session.

## Roles

- `OWNER`: sole platform owner; may create rooms, invite/remove participants, end rooms, manage registration requests, change global settings, and assign/revoke ADMIN.
- `ADMIN`: may receive only explicitly delegated operational permissions. ADMIN cannot transfer ownership, assign another ADMIN, alter owner identity, or access/change NeuroCore learning memory unless a separate permission is deliberately granted.
- `FRIEND`: may join rooms only by owner invitation and may participate in a call. FRIEND cannot create rooms, invite others, change settings, or modify the brain's persistent memory.
- `PENDING`: no room or learning access until approved.

The current Android `RegistrationRolePolicy` is a client-side contract for UI consistency only. Every permission must be independently enforced by the backend.

## Not yet connected

The repository currently contains the owner mailbox constant, role contract, and UI preview. It does not yet contain a production registration backend, identity-provider verification, mail transport, secure approval web page, database, or server-enforced role authorization. Therefore real signup, email delivery, and approve/reject actions are not operational yet.

Do not put SMTP passwords, mail-provider API keys, OAuth client secrets, or database credentials in the Android app or Git repository. They belong in server-side secret storage. The owner must configure the mail provider and backend deployment before first registration can be accepted.

## Free-only Gemini voice preference

The initial selected voice is `Fenrir` with the `Дружелюбный` speaking style. The preference is a source-level default and must be retained when a compatible free-tier Gemini speech model is switched. A model-list API response does not itself prove free-tier eligibility; runtime selection must verify model capability and the current project's free-tier/quota status. Never fall back to paid billing.
