# Accounts, platform ownership, and room permissions

## Product model

NeuroCore Live is a platform fully controlled by one platform owner. Other users are the owner's
friends/guests. They may participate in a call with the owner and NeuroCore only when the owner
invites them.

This is not a collaborative workspace. Friends cannot jointly administer the platform, change
NeuroCore's configuration or memory, edit shared application data, create calls, or manage other
participants.

## Registration and owner approval

Registration is request-based; creating an account does not immediately grant access to the
platform.

1. A person signs up using a supported identity provider (initially Yandex ID and/or Google).
2. The backend validates the provider's authentication response and verifies the account's email
   address. It must not trust an email address typed into a client form.
3. The new account is created in a `PENDING_APPROVAL` state with no call or platform access.
4. The backend sends a registration notification to the owner's configured notification email.
   The notification contains only the information needed to review the request, such as display
   name, verified email, provider, and request time. Never include passwords, OAuth access tokens,
   refresh tokens, or provider secrets.
5. The owner reviews the request in an authenticated owner-only approval screen and chooses
   approve as `FRIEND` or reject. A request must not be able to self-select its role. A separate
   `OWNER` option, if exposed in the review UI, must start a protected ownership-transfer flow;
   it must never create a second owner. A notification email may link to the review screen, but
   opening the email alone must not approve the request.
6. The owner may approve a request as `FRIEND` or assign the restricted `ADMIN` role, reject it,
   or start the separate protected `OWNER` transfer flow. On rejection, the account remains denied
   and cannot sign in to protected app features. Transferring `OWNER` is a separate, re-authenticated,
   audited operation that atomically replaces the single existing owner.

Pending users must not be able to create calls, join calls, access other users' data, or invoke
platform APIs. Add rate limits and abuse protection to registration and notification delivery.
The owner must be able to revoke a friend's access later.

## Platform owner bootstrap

There is exactly one platform owner. The first owner is provisioned securely during backend
deployment or through a one-time, protected setup procedure. Do not automatically make the first
person who registers the owner.

The owner's identity is verified by the identity provider. For Yandex ID, bind the owner record to
the stable provider account identifier returned by a validated Yandex authentication flow, not
just a display name or unverified client-supplied email. The configured owner notification email
is a separate delivery destination and is not, by itself, proof of owner identity.

The owner identity and notification destination are stored in protected backend configuration or
database records with tightly restricted administrative access. Never put owner identifiers,
passwords, OAuth client secrets, access tokens, or role-granting tokens in the Android APK or
public source repository. A normal registration or email notification must never be able to
change the owner identity.

## Platform owner permissions

Only the verified owner may:
- approve or reject registration requests;
- create and start a call with NeuroCore;
- invite/add friends to that call;
- revoke invitations and remove participants;
- end the call for everyone;
- change platform-wide settings, NeuroCore configuration, provider configuration, and shared
  platform resources.

Neither ADMIN nor FRIEND may create a call or change NeuroCore's persistent learning memory.
ADMIN may perform only operations explicitly delegated by the owner; FRIEND cannot invite other
users or change the call's shared configuration.

## Friend/guest permissions

An approved friend may:
- sign in to their own account;
- accept a valid invitation issued by the owner;
- join the invited call with the owner and NeuroCore;
- speak and listen according to the call's audio-routing permissions;
- manage permitted personal profile and local audio preferences.

A friend may not:
- create or start calls;
- invite, add, remove, or manage participants;
- approve other accounts;
- change room settings, shared prompts, NeuroCore configuration, or platform memory;
- edit another user's history or private data;
- administer provider keys, model routing, or platform settings;
- keep access after the owner revokes the invitation or removes them.

The call is for conversation with NeuroCore, not shared editing or co-administration. Any
participant-facing controls must be limited to their own local audio preferences unless the owner
explicitly changes the room policy.

## Server-side enforcement

The backend must authenticate every request and enforce account state and permissions on every
privileged operation. Hiding an action in the Android interface is only a usability measure and is
not authorization. The server must reject forged client requests from pending or ordinary accounts,
including requests to create calls, issue invitations, modify shared state, or manage participants.

Suggested account/role model:
- `PENDING_APPROVAL`: registered but awaiting the owner's decision; no protected access;
- `ADMIN`: restricted operational role explicitly assigned by the owner; cannot change ownership,
  assign another administrator, or modify NeuroCore's persistent learning memory;
- `FRIEND`: approved ordinary account;
- `OWNER`: the single platform owner, provisioned securely out of band;
- call membership: separately stored per call and granted only by an owner-issued invitation.

## Invitations

Invitations must be generated by the backend, scoped to one call, revocable, and optionally
time-limited. A user who is not invited must not be able to join by guessing a call identifier.
The owner can revoke access at any time.

## Privacy

Users can read only their own private history by default. Call participants can access only the
conversation data explicitly shared within that call. Platform ownership does not automatically
grant unrestricted access to every user's private history. Friends cannot browse each other's
private history.


See [REGISTRATION_APPROVAL_WORKFLOW.md](REGISTRATION_APPROVAL_WORKFLOW.md) for the request queue, owner email notification, role review, and protected ownership-transfer contract.
