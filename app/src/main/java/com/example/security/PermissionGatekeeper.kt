package com.example.security

import com.example.core.database.AgentRepository
import com.example.core.model.PendingPermissionRequest
import com.example.core.model.PermissionDecision
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import com.example.core.model.ToolRiskLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class PermissionGatekeeper(
    private val repository: AgentRepository
) {
    private val requestMutex = Mutex()
    private val sessionAllowCache = mutableSetOf<ToolKind>()

    private val _pendingRequest = MutableStateFlow<PendingPermissionRequest?>(null)
    val pendingRequest: StateFlow<PendingPermissionRequest?> = _pendingRequest.asStateFlow()

    private var activeDeferred: CompletableDeferred<PermissionDecision>? = null

    fun classifyRisk(toolKind: ToolKind): ToolRiskLevel {
        return when (toolKind) {
            ToolKind.FILE_LIST,
            ToolKind.FILE_READ,
            ToolKind.PROJECT_SEARCH,
            ToolKind.MEMORY_SEARCH,
            ToolKind.MEMORY_SAVE -> ToolRiskLevel.LOW
            ToolKind.FILE_WRITE,
            ToolKind.PROJECT_MANAGE,
            ToolKind.TEST_RUN,
            ToolKind.WEB_SEARCH,
            ToolKind.WEB_FETCH,
            ToolKind.WEBVIEW_FETCH -> ToolRiskLevel.MEDIUM
            ToolKind.FILE_DELETE,
            ToolKind.SHELL_EXEC,
            ToolKind.PYTHON_EXEC,
            ToolKind.FILE_DOWNLOAD -> ToolRiskLevel.HIGH
        }
    }

    suspend fun requestApprovalIfNeeded(
        toolKind: ToolKind,
        actionTitle: String,
        actionSummary: String,
        rawPayload: String
    ): PermissionDecision {
        val policyMode = repository.getToolPermissionMode(toolKind)
        if (policyMode == ToolPermissionMode.DENY_ALWAYS) {
            return PermissionDecision.DENY
        }
        if (policyMode == ToolPermissionMode.ALLOW_ALWAYS || sessionAllowCache.contains(toolKind)) {
            return PermissionDecision.ALLOW_FOR_SESSION
        }

        return requestMutex.withLock {
            // Re-check session cache after acquiring lock
            if (sessionAllowCache.contains(toolKind)) {
                return@withLock PermissionDecision.ALLOW_FOR_SESSION
            }
            val deferred = CompletableDeferred<PermissionDecision>()
            activeDeferred = deferred
            _pendingRequest.value = PendingPermissionRequest(
                requestId = UUID.randomUUID().toString(),
                toolKind = toolKind,
                riskLevel = classifyRisk(toolKind),
                actionTitle = actionTitle,
                actionSummary = actionSummary,
                rawPayload = rawPayload
            )
            try {
                val decision = deferred.await()
                if (decision == PermissionDecision.ALLOW_FOR_SESSION) {
                    sessionAllowCache.add(toolKind)
                }
                decision
            } finally {
                activeDeferred = null
                _pendingRequest.value = null
            }
        }
    }

    /**
     * Always asks the user explicitly (bypasses ALLOW_ALWAYS and session cache).
     * Used after reading external website content before deletion or outbound data transmission.
     */
    suspend fun requestForcedApproval(
        toolKind: ToolKind,
        actionTitle: String,
        actionSummary: String,
        rawPayload: String,
        reason: String
    ): PermissionDecision {
        val policyMode = repository.getToolPermissionMode(toolKind)
        if (policyMode == ToolPermissionMode.DENY_ALWAYS) {
            return PermissionDecision.DENY
        }
        return requestMutex.withLock {
            val deferred = CompletableDeferred<PermissionDecision>()
            activeDeferred = deferred
            _pendingRequest.value = PendingPermissionRequest(
                requestId = UUID.randomUUID().toString(),
                toolKind = toolKind,
                riskLevel = ToolRiskLevel.HIGH,
                actionTitle = actionTitle,
                actionSummary = actionSummary,
                rawPayload = rawPayload,
                forcedApprovalReason = reason
            )
            try {
                // Never cache forced post-web-read approvals for the session
                val decision = deferred.await()
                if (decision == PermissionDecision.ALLOW_FOR_SESSION) PermissionDecision.ALLOW_ONCE else decision
            } finally {
                activeDeferred = null
                _pendingRequest.value = null
            }
        }
    }

    fun resolvePendingRequest(decision: PermissionDecision) {
        activeDeferred?.complete(decision)
    }

    fun resetSessionApprovals() {
        sessionAllowCache.clear()
    }

    fun activeSessionApprovedTools(): Set<ToolKind> = sessionAllowCache.toSet()
}
