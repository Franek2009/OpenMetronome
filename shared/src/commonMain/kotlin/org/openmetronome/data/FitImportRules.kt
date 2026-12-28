package org.openmetronome.data

import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionProblem

data class StoredFitMatch(
    val activityId: String,
    val importKey: String?,
    val deletedAt: Long?,
    val updatedAt: Long,
)

data class FitImportCandidate(val fileSha256: String, val session: FitSession)

data class FitDescription(
    val kind: org.openmetronome.domain.model.MusicActivityKind,
    val zoneId: String,
    val instrument: String? = null,
    val note: String? = null,
)

data class FitBatchMatch(val index: Int, val key: String, val exact: StoredFitMatch?)

data class FitImportPreview(
    val key: String?,
    val summaryOnly: Boolean,
    val exact: StoredFitMatch?,
    val exactInBatch: Boolean,
    val possible: List<StoredFitMatch>,
    /** Candidate indices distinguish repeated occurrences of the same key. */
    val possibleInBatch: List<FitBatchMatch>,
    val problem: FitSessionProblem? = null,
) {
    val selectedByDefault: Boolean get() = key != null && !summaryOnly && exact == null && !exactInBatch &&
        possible.isEmpty() && possibleInBatch.isEmpty()
}

data class FitImportSelection(
    val index: Int,
    val expected: FitImportPreview,
    val description: FitDescription,
    val confirmPossible: Boolean = false,
    val confirmSummaryOnly: Boolean = false,
    val restoreDeleted: Boolean = false,
)

class FitImportConflict : IllegalStateException("FIT import preview is no longer valid")

object FitImportRules {
    inline fun preview(candidates: List<FitImportCandidate>,
        findExact: (String) -> StoredFitMatch?,
        findPossible: (FitImportIdentity) -> List<StoredFitMatch>): List<FitImportPreview> {
        require(candidates.size <= 100)
        val identities = candidates.map {
            if (it.session is FitSession.Invalid) null else FitImportIdentity.from(it.fileSha256, it.session)
        }
        val exactMatches = identities.map { identity -> identity?.let { findExact(it.key) } }
        return identities.mapIndexed { index, identity ->
            if (identity == null) {
                FitImportPreview(null, false, null, false, emptyList(), emptyList(),
                    (candidates[index].session as FitSession.Invalid).reason)
            } else {
                val exact = exactMatches[index]
                val possible = findPossible(identity).filter { it.importKey != identity.key }
                FitImportPreview(identity.key, candidates[index].session is FitSession.SummaryOnly, exact,
                    (0 until index).any { identities[it]?.key == identity.key }, possible,
                    identities.mapIndexedNotNull { otherIndex, other ->
                        if (otherIndex != index && other != null && other.key != identity.key && identity.possiblyMatches(other)) {
                            FitBatchMatch(otherIndex, other.key, exactMatches[otherIndex])
                        } else null
                    }, (candidates[index].session as? FitSession.SummaryOnly)?.reason)
            }
        }
    }

    fun validate(current: List<FitImportPreview>, selections: List<FitImportSelection>):
        List<Pair<FitImportSelection, FitImportPreview>> {
        require(selections.map { it.index }.distinct().size == selections.size)
        val selected = selections.map {
            val row = current.getOrNull(it.index) ?: throw FitImportConflict()
            if (row != it.expected) throw FitImportConflict()
            if (row.key == null || row.exactInBatch || (row.exact != null && row.exact.deletedAt == null)) {
                throw FitImportConflict()
            }
            if (row.exact != null) {
                check(it.restoreDeleted)
            } else {
                check(!it.restoreDeleted)
                check(!row.summaryOnly || it.confirmSummaryOnly)
                check((row.possible.isEmpty() && row.possibleInBatch.isEmpty()) || it.confirmPossible)
            }
            it to row
        }
        check(selected.map { it.second.key }.distinct().size == selected.size)
        return selected
    }
}
