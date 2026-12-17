# Registration approval workflow

## One request queue, two owner review surfaces

Every successful sign-up creates exactly one registration request. That same request must appear in:
- the owner-only **Requests** screen inside the NeuroCore Live Android app; and
- an email notification delivered to the owner's configured notification mailbox.

Both surfaces must read and update the same backend request record. They must never create separate copies or allow conflicting decisions. Status changes made in either surface must appear in the other after refresh/realtime synchronization.

## Registration states

- `PENDING_APPROVAL`: identity provider sign-in succeeded, but the owner has not reviewed the request. No protected platform or call access.
- `APPROVED`: approved as a `FRIEND` account.
- `REJECTED`: denied; protected sign-in and platform access are blocked.
- `REVOKED`: previously approved friend whose access the owner has withdrawn.

The backend must validate the identity-provider response (Yandex ID or Google) and obtain the provider-verified identity and verified email. Never trust a client-submitted email, display name, provider ID, or requested role.

## Owner notification email

For each new pending request, send a notification to the configured owner notification address. Configure the destination as a backend secret/environment variable:

```text
OWNER_NOTIFICATION_EMAIL=<owner's verified notification mailbox>
```

The owner notification mailbox supplied for this project is configured operationally as `damir.sagdulin@yandex.ru`; do not commit the real address, SMTP credentials, OAuth secrets, or tokens to source control or package them in the Android app. Set the value in the hosting provider's secret manager.

The email contains the request summary (request ID, display name, verified email, identity provider, registration time), current status, and a secure **Review request** link. It must not contain passwords, access tokens, refresh tokens, or provider secrets.

### Review from email

Email clients do not reliably support secure interactive forms, so do not put role-changing HTML forms or one-click approval links directly in the email. The email's review link opens a protected, mobile-friendly web review page for that exact request.

On that page the owner can:
1. choose **FRIEND** and approve the request;
2. choose restricted **ADMIN** and approve with limited administrative permissions;
3. reject the request; or
4. initiate a separate **Transfer OWNER** procedure.

The web page must require an authenticated owner session, fresh re-authentication for sensitive decisions, CSRF protection, and server-side authorization. Use a short-lived, single-use, opaque review token bound to the request and owner session; store only its hash server-side. Opening the link must not itself approve or reject anything. Never treat possession of the email address or a forwarded link alone as proof of owner identity.

## Review inside the Android app

The owner-only Requests screen shows the same pending request records and supports the same choices as the email review page: approve as `FRIEND`, approve as restricted `ADMIN`, reject, or initiate the separate protected owner-transfer flow. The Android app must call the backend API; it must not make local-only role changes.

After a decision from either surface, the backend updates the single request record and records an audit event. The other surface reflects the new status and prevents a second/conflicting decision.

## Role rules

1. **Approve as FRIEND** — the default approval path. The account becomes an approved friend and may join only calls for which the owner has issued a valid invitation.
2. **Approve as ADMIN** — an explicit owner-only assignment with restricted operational permissions. ADMIN cannot transfer ownership, assign another ADMIN, change global provider credentials, or modify NeuroCore's persistent learning memory.
3. **Reject** — the account is denied and receives no protected access.
4. **Transfer OWNER** — this is not ordinary approval and must never create a second owner. It is a separate, high-risk ownership-transfer flow requiring fresh owner re-authentication, explicit confirmation, an audit record, and an atomic server transaction that replaces the single owner identity. The previous owner loses OWNER permissions after the transfer unless a separate non-administrative state is defined.

The request submitter cannot choose their own role. Ordinary approval endpoints may accept `FRIEND`, restricted `ADMIN`, or `REJECT`; ownership transfer uses a separate protected endpoint. The backend is authoritative even if the UI offers a role selector.

## Required server checks

- Only the currently configured owner may list and review pending requests.
- Only pending requests may be approved or rejected.
- Every review action must include an authenticated session and server-side owner authorization.
- Apply idempotency and audit logging to approval, rejection, revocation, and ownership transfer.
- Rate-limit sign-up and notification delivery.
- Do not let a pending account enumerate other users, rooms, invitations, or histories.
- Revoke active sessions/tokens when an account is rejected or revoked, as appropriate.
- The owner notification email is a delivery destination only; it is not proof of platform ownership.
- The first owner is provisioned out-of-band during backend deployment. Never infer the owner from the first registration or from a role selected in the Android client.

## Current app status

The Android app contains the Requests screen foundation, owner notification destination, and client-side role contract. The actual request queue, email delivery, protected web review page, authentication, approval API, and ownership-transfer endpoint are not connected yet. The email value shown by the Android client is display configuration only; the deployed backend must independently configure the notification destination and mail-provider credentials in server-side secret storage. Do not present placeholder content as real requests or claim that approval is operational until those services are implemented and tested.
