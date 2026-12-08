package cn.tokikey.android.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object MergeEngine {
    fun normalizeSecret(raw: String): String =
        raw.filter { !it.isWhitespace() && it != '-' && it != '=' }.uppercase()

    fun contentFingerprint(item: TokenItem): String {
        val tt = item.tokenType.wire
        val alg = item.algorithm.wire
        return "$tt|${normalizeSecret(item.secret)}|$alg|${item.digits}|${item.period}"
    }

    fun itemStateFingerprint(item: TokenItem): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(item.toJson().toString().toByteArray(StandardCharsets.UTF_8))
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "${item.updatedAtMs}:${item.deleted}:$hex"
    }

    fun tokenDisplayLabel(item: TokenItem): String {
        val iss = item.issuer.trim()
        val acc = item.account.trim()
        return when {
            iss.isNotEmpty() && acc.isNotEmpty() -> "$iss($acc)"
            iss.isNotEmpty() -> iss
            acc.isNotEmpty() -> acc
            else -> item.id.take(8)
        }
    }

    fun shouldReplace(existing: TokenItem, incoming: TokenItem): Boolean {
        if (existing == incoming) return false
        if (incoming.updatedAtMs != existing.updatedAtMs) {
            return incoming.updatedAtMs > existing.updatedAtMs
        }
        if (incoming.deleted != existing.deleted) {
            return incoming.deleted && !existing.deleted
        }
        return incoming.toJson().toString() > existing.toJson().toString()
    }

    fun mergeItems(local: List<TokenItem>, remote: List<TokenItem>): List<TokenItem> {
        val byId = LinkedHashMap<String, TokenItem>(local.size + remote.size)
        for (item in local) byId[item.id] = item
        for (item in remote) {
            val cur = byId[item.id]
            if (cur == null || shouldReplace(cur, item)) {
                byId[item.id] = item
            }
        }
        return sortItems(byId.values.toList())
    }

    private fun richnessScore(item: TokenItem): Int {
        var score = 0
        if (item.pinned) score += 4
        if (item.icon.trim().isNotEmpty()) score += 2
        if (item.note.trim().isNotEmpty()) score += 1
        if (item.issuer.trim().isNotEmpty()) score += 1
        return score
    }

    private fun isBetterWinner(candidate: TokenItem, current: TokenItem): Boolean {
        val cRich = richnessScore(candidate)
        val curRich = richnessScore(current)
        if (cRich != curRich) return cRich > curRich
        if (candidate.updatedAtMs != current.updatedAtMs) return candidate.updatedAtMs > current.updatedAtMs
        return candidate.id < current.id
    }

    /**
     * Deterministic content-level deduplication aligned byte-for-byte with Rust core/src/merge.rs.
     * Uses deterministic tombstone timestamp `max(winner, loser) + 1` (never wall clock) to prevent ping-pong loops.
     */
    fun dedupItems(items: List<TokenItem>): Pair<List<TokenItem>, List<String>> {
        val out = items.toMutableList()
        val groups = LinkedHashMap<String, MutableList<Int>>()
        for (i in out.indices) {
            val it = out[i]
            if (!it.deleted && normalizeSecret(it.secret).isNotEmpty()) {
                groups.getOrPut(contentFingerprint(it)) { mutableListOf() }.add(i)
            }
        }
        val deduped = mutableListOf<String>()
        for (indices in groups.values) {
            if (indices.size <= 1) continue
            var winnerIdx = indices[0]
            for (idx in indices.drop(1)) {
                if (isBetterWinner(out[idx], out[winnerIdx])) winnerIdx = idx
            }
            val winnerTs = out[winnerIdx].updatedAtMs
            for (idx in indices) {
                if (idx == winnerIdx) continue
                val loser = out[idx]
                out[idx] = loser.copy(
                    deleted = true,
                    updatedAtMs = maxOf(winnerTs, loser.updatedAtMs) + 1L,
                )
                deduped += tokenDisplayLabel(loser)
            }
        }
        return sortItems(out) to deduped
    }

    fun mergeAndDedup(local: List<TokenItem>, remote: List<TokenItem>): Pair<List<TokenItem>, List<String>> {
        return dedupItems(mergeItems(local, remote))
    }

    private fun sortItems(items: List<TokenItem>): List<TokenItem> =
        items.sortedWith(
            compareByDescending<TokenItem> { it.pinned }
                .thenBy { it.issuer.lowercase() }
                .thenBy { it.account.lowercase() }
                .thenBy { it.id }
        )
}
