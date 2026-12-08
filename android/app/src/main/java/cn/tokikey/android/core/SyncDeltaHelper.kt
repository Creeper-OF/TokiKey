package cn.tokikey.android.core

import org.json.JSONArray
import org.json.JSONObject

internal object SyncDeltaHelper {
    fun computeFingerprints(items: List<TokenItem>): Map<String, String> =
        items.associate { it.id to MergeEngine.itemStateFingerprint(it) }

    fun summarizeDirty(
        dirty: List<TokenItem>,
        syncedFps: Map<String, String>,
        useE2ee: Boolean,
    ): String {
        val added = mutableListOf<String>()
        val edited = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        for (it in dirty) {
            val lbl = MergeEngine.tokenDisplayLabel(it)
            when {
                it.deleted -> deleted += lbl
                syncedFps.containsKey(it.id) -> edited += lbl
                else -> added += lbl
            }
        }
        fun fmt(verb: String, list: List<String>): String? {
            if (list.isEmpty()) return null
            if (useE2ee) return "$verb ${list.size} 条(加密)"
            val preview = list.take(3).joinToString("、")
            return if (list.size > 3) "$verb ${list.size} 条($preview 等)" else "$verb $preview"
        }
        val parts = listOfNotNull(fmt("新增", added), fmt("修改", edited), fmt("删除", deleted))
        return if (parts.isEmpty()) "增量同步" else parts.joinToString("，")
    }

    fun buildLocalDiffSummary(
        pushSummary: String,
        accepted: Int,
        cleanedLocal: List<TokenItem>,
        remoteItems: List<TokenItem>,
        totalDeduped: Int,
    ): String {
        val parts = mutableListOf<String>()
        if (pushSummary.isNotEmpty() && accepted > 0) {
            parts += "上行：$pushSummary"
        }
        if (remoteItems.isNotEmpty()) {
            val localById = cleanedLocal.associateBy { it.id }
            val rAdd = mutableListOf<String>()
            val rEdit = mutableListOf<String>()
            val rDel = mutableListOf<String>()
            for (ri in remoteItems) {
                val lbl = MergeEngine.tokenDisplayLabel(ri)
                val li = localById[ri.id]
                when {
                    li == null -> if (!ri.deleted) rAdd += lbl
                    li != ri -> if (ri.deleted && !li.deleted) rDel += lbl else if (!ri.deleted) rEdit += lbl
                }
            }
            if (rAdd.isNotEmpty()) parts += "下行新增 ${rAdd.joinToString("、")}"
            if (rEdit.isNotEmpty()) parts += "下行更新 ${rEdit.joinToString("、")}"
            if (rDel.isNotEmpty()) parts += "下行删除 ${rDel.joinToString("、")}"
        }
        if (totalDeduped > 0) parts += "自动去重 $totalDeduped 条"
        return if (parts.isEmpty()) "同步完成，无新增差异" else parts.joinToString("；")
    }

    fun sealBatch(items: List<TokenItem>, kdf: KdfParams?, key: ByteArray?): JSONArray {
        val arr = JSONArray()
        for (item in items) {
            val env = if (kdf != null && key != null) {
                VaultCrypto.sealSyncItemE2ee(item, kdf, key)
            } else {
                VaultCrypto.sealSyncItemPlain(item)
            }
            arr.put(env.toJson())
        }
        return arr
    }

    fun fingerprintsToJson(fps: Map<String, String>): JSONObject = JSONObject().apply {
        for ((k, v) in fps) put(k, v)
    }

    fun fingerprintsFromJson(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            out[k] = o.optString(k, "")
        }
        return out
    }
}
