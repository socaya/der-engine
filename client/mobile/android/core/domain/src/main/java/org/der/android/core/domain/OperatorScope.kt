package org.der.android.core.domain

/**
 * The operator's assigned org-unit scope, as reported by DER's
 * `/api/me` after sign-in. DER's MeController projects per-user
 * scope narrowing (FR-OU-005) on top of the appliance's bound OU,
 * so [capture] is the write-scope (dataValueSet / event / enrolment
 * targets) and [dataView] is the read-scope (analytics + list
 * filtering). Both arrays are typically a single entry on an edge
 * appliance but the domain shape stays plural for future multi-OU
 * assignments.
 */
data class OperatorScope(
    val capture: List<OperatorOrgUnit>,
    val dataView: List<OperatorOrgUnit>,
    val warnings: List<String>,
) {
    val primary: OperatorOrgUnit? get() = capture.firstOrNull() ?: dataView.firstOrNull()
    val hasSingleCaptureOu: Boolean get() = capture.size == 1
    val isUnbound: Boolean get() = capture.isEmpty() && dataView.isEmpty()
}

data class OperatorOrgUnit(
    val id: String,
    val displayName: String,
    val path: String,
)
