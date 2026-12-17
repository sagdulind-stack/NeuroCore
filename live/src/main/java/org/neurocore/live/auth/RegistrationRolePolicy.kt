package org.neurocore.live.auth

/**
 * Role rules shared as a source-level contract.
 *
 * These checks are useful for UI consistency only. The production backend MUST repeat every
 * check using authenticated server-side identity; client-side code is never an authority.
 */
enum class LiveAccountRole {
    OWNER,
    ADMIN,
    FRIEND,
    PENDING
}

enum class RegistrationDecision {
    APPROVE_FRIEND,
    APPROVE_ADMIN,
    TRANSFER_OWNER,
    REJECT
}

object RegistrationRolePolicy {
    fun canCreateRoom(role: LiveAccountRole): Boolean =
        role == LiveAccountRole.OWNER

    fun canInviteParticipants(role: LiveAccountRole): Boolean =
        role == LiveAccountRole.OWNER

    fun canChangeGlobalSettings(role: LiveAccountRole): Boolean =
        role == LiveAccountRole.OWNER

    fun canManageRegistrationQueue(role: LiveAccountRole): Boolean =
        role == LiveAccountRole.OWNER

    fun canJoinInvitedRoom(role: LiveAccountRole): Boolean =
        role == LiveAccountRole.OWNER ||
            role == LiveAccountRole.ADMIN ||
            role == LiveAccountRole.FRIEND

    fun canChangeOwnerOrAssignAdmin(role: LiveAccountRole): Boolean =
        role == LiveAccountRole.OWNER

    fun canReceiveDecision(actor: LiveAccountRole, decision: RegistrationDecision): Boolean =
        actor == LiveAccountRole.OWNER &&
            decision in setOf(
                RegistrationDecision.APPROVE_FRIEND,
                RegistrationDecision.APPROVE_ADMIN,
                RegistrationDecision.TRANSFER_OWNER,
                RegistrationDecision.REJECT
            )
}
