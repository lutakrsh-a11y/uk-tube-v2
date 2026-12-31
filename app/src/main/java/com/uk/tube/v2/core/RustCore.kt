package com.uk.tube.v2.core

import org.json.JSONObject

data class ClassifyResult(
    val kind: String,
    val word: String,
    val category: String,
    val blocked: Boolean
) {
    val isAllowedStudy: Boolean
        get() = !blocked && kind == "study"

    companion object {
        fun unverified() = ClassifyResult("unverified", "", "", true)

        fun fromJson(raw: String): ClassifyResult = try {
            val o = JSONObject(raw)
            ClassifyResult(
                kind = o.optString("kind", "unverified"),
                word = o.optString("word", ""),
                category = o.optString("category", ""),
                blocked = o.optBoolean("blocked", true)
            )
        } catch (_: Exception) {
            unverified()
        }
    }
}

object RustCore {
    init {
        System.loadLibrary("uktube_core")
    }

    external fun nativeInit(stateDir: String): Int
    external fun nativeClassify(text: String, ytCategory: String): String
    external fun nativeFreeSecondsLeft(): Int
    external fun nativeIsSetupDone(): Boolean
    external fun nativeLockedCatsJson(): String
    external fun nativeAllCatsJson(): String
    external fun nativeAiConfigJson(): String
    external fun nativeAiHasPass(): Boolean
    external fun nativeAiVerifyOrSetPass(pass: String): Boolean
    external fun nativeAiChangePass(oldPass: String, newPass: String): Boolean
    external fun nativeAiNextCandidate(keyCount: Int): String
    external fun nativeAiReportStatus(model: String, keyIndex: Int, statusCode: Int, keyCount: Int)
    external fun nativeAiResetKeyCooldowns()

    fun classify(text: String, ytCategory: String = ""): ClassifyResult {
        return try {
            ClassifyResult.fromJson(nativeClassify(text, ytCategory))
        } catch (_: Throwable) {
            ClassifyResult.unverified()
        }
    }
}
