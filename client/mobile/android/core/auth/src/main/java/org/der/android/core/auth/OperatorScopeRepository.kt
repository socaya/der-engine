package org.der.android.core.auth

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.der.android.core.data.network.DerApi
import org.der.android.core.data.network.MeOrgUnitDto
import org.der.android.core.domain.OperatorOrgUnit
import org.der.android.core.domain.OperatorScope
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

private val Context.scopeDataStore by preferencesDataStore(name = "der-operator-scope")

/**
 * Operator-scope cache. Persists the org-units DER's `/api/me`
 * reports for the signed-in user so capture, data-entry and tracker
 * screens can pre-fill their `orgUnit` state instead of making the
 * operator type a UID. Refreshes lazily on sign-in and on demand.
 *
 * The store is session-scoped — cleared on sign-out so a different
 * operator on the same handheld never inherits a stale scope.
 */
@Singleton
class OperatorScopeRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: DerApi,
    private val json: Json,
) {
    val scope: Flow<OperatorScope?> =
        context.scopeDataStore.data.map { it.toScope() }

    suspend fun current(): OperatorScope? = scope.first()

    /** Pulls `/api/me`, persists capture + dataView OUs. Returns the
     *  fresh scope on success; swallows transport errors because a
     *  missing scope must not block the sign-in flow — the capture
     *  screens fall back to their existing free-text orgUnit field. */
    suspend fun refresh(): OperatorScope? {
        return try {
            val resp = api.getMe()
            val body = resp.body()
            if (!resp.isSuccessful || body == null) {
                Timber.w("getMe returned HTTP %d", resp.code())
                return null
            }
            val fresh = OperatorScope(
                capture = body.organisationUnits.mapNotNull { it.toDomain() },
                dataView = body.dataViewOrganisationUnits.mapNotNull { it.toDomain() },
                warnings = body.warnings,
            )
            persist(fresh)
            fresh
        } catch (t: Throwable) {
            Timber.w(t, "getMe failed — operator scope will remain empty")
            null
        }
    }

    suspend fun clear() {
        context.scopeDataStore.edit { it.clear() }
    }

    private val ouListSerializer = ListSerializer(OrgUnitRecord.serializer())
    private val warningsSerializer = ListSerializer(String.serializer())

    private suspend fun persist(scope: OperatorScope) {
        context.scopeDataStore.edit { prefs ->
            prefs[ScopeKeys.CAPTURE] =
                json.encodeToString(ouListSerializer, scope.capture.map { it.toRecord() })
            prefs[ScopeKeys.DATA_VIEW] =
                json.encodeToString(ouListSerializer, scope.dataView.map { it.toRecord() })
            prefs[ScopeKeys.WARNINGS] =
                json.encodeToString(warningsSerializer, scope.warnings)
        }
    }

    private fun Preferences.toScope(): OperatorScope? {
        val captureJson = this[ScopeKeys.CAPTURE] ?: return null
        val dataViewJson = this[ScopeKeys.DATA_VIEW] ?: "[]"
        val warningsJson = this[ScopeKeys.WARNINGS] ?: "[]"
        val capture = runCatching {
            json.decodeFromString(ouListSerializer, captureJson).map { it.toDomain() }
        }.getOrDefault(emptyList())
        val dataView = runCatching {
            json.decodeFromString(ouListSerializer, dataViewJson).map { it.toDomain() }
        }.getOrDefault(emptyList())
        val warnings = runCatching {
            json.decodeFromString(warningsSerializer, warningsJson)
        }.getOrDefault(emptyList())
        return OperatorScope(capture, dataView, warnings)
    }
}

@Serializable
private data class OrgUnitRecord(
    val id: String,
    val displayName: String,
    val path: String,
)

private fun OperatorOrgUnit.toRecord() = OrgUnitRecord(id, displayName, path)
private fun OrgUnitRecord.toDomain() = OperatorOrgUnit(id, displayName, path)
private fun MeOrgUnitDto.toDomain(): OperatorOrgUnit? {
    if (id.isBlank()) return null
    return OperatorOrgUnit(
        id = id,
        displayName = displayName.orEmpty().ifBlank { id },
        path = path.orEmpty(),
    )
}

private object ScopeKeys {
    val CAPTURE = stringPreferencesKey("capture-ous")
    val DATA_VIEW = stringPreferencesKey("dataview-ous")
    val WARNINGS = stringPreferencesKey("warnings")
}
