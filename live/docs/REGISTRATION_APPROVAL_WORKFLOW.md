# Registration approval workflow

## Registration states

- `PENDING_APPROVAL`: identity provider sign-in succeeded, but the owner has not reviewed the request. No protected platform or call access.
- `APPROVED`: approved as a `FRIEND` account.
- `REJECTED`: denied; protected sign-in and platform access are blocked.
- `REVOKED`: previously approved friend whose access the owner has withdrawn.

The backend must validate the identity-provider response (Yandex ID or Google) and obtain the provider-verified identity and verified email. Never trust a client-submitted email, display name, provider ID, or requested role.

## Owner notification

For each new registration, the backend sends an email notification to the configured owner notification address. Configure the destination as a backend secret/environment variable:

```text
OWNER_NOTIFICATION_EMAIL=<owner's verified notification mailbox>
```

The owner notification mailbox supplied for this project is configured operationally as `damir.sagdulin@yandex.ru`; do not commit the real address, SMTP credentials, OAuth secrets, or tokens to source control or package them in the Android app. Set the value in the hosting provider's secret manager.

The email should contain only review information: request ID, display name, verified email, identity provider, and registration timestamp. It must not contain passwords, access tokens, refresh tokens, or provider secrets. The email is a notification, not an approval action. Any review link must require an authenticated owner session and server-side authorization.

## Owner review screen

The owner-only screen lists pending requests and supports these decisions:

1. **Approve as FRIEND** — the default and normal approval path. The account becomes an approved friend and may join only calls for which the owner has issued a valid invitation.
2. **Reject** — the account is denied and receives no protected access.
3. **Transfer OWNER** — this is not an ordinary role choice and must never create a second owner. It is a separate, high-risk ownership-transfer flow requiring fresh owner re-authentication, explicit confirmation, an audit record, and an atomic server transaction that changes the single owner identity. The previous owner loses OWNER permissions after the transfer unless the product later defines a separate non-administrative account state.

The app may display the role choice in each request review card, but the backend is authoritative. A client cannot submit arbitrary `OWNER` role assignments. Ordinary approval endpoints must accept only `FRIEND` or `REJECT`; ownership transfer uses a separate protected endpoint.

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

The Android app contains a registration-requests management screen that explains the workflow and the FRIEND/OWNER distinction. The screen is currently a UI foundation: there is no connected registration backend, request queue, email delivery, approval API, or ownership-transfer endpoint yet. Do not present placeholder content as real requests or claim that approval is operational until those services are implemented and tested.
