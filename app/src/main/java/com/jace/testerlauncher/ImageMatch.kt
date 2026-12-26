package com.jace.testerlauncher

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions

/**
 * 스크린샷 속 앱 이름 읽기.
 * 구글 ML Kit 글자 인식(한글+영문)을 폰 안에서 실행한다. 그림은 인터넷으로 보내지 않는다.
 */
object ImageMatch {

    /** 여러 그림의 글자를 줄 단위로 읽어 onDone(줄 목록) 호출. 실패한 그림은 건너뜀 */
    fun readLines(ctx: Context, uris: List<Uri>, onDone: (List<String>) -> Unit) {
        val client = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        val out = ArrayList<String>()
        fun step(i: Int) {
            if (i >= uris.size) {
                try { client.close() } catch (_: Exception) {}
                onDone(out)
                return
            }
            val image = try { InputImage.fromFilePath(ctx, uris[i]) } catch (_: Exception) { null }
            if (image == null) { step(i + 1); return }
            client.process(image)
                .addOnSuccessListener { text ->
                    for (b in text.textBlocks) for (l in b.lines) out.add(l.text)
                    step(i + 1)
                }
                .addOnFailureListener { step(i + 1) }
        }
        step(0)
    }

    /** 비교용으로 정리: 소문자, 공백·기호 제거, 말줄임표 제거 */
    fun norm(s: String): String =
        s.lowercase()
            .replace("…", "")
            .replace("...", "")
            .filter { it.isLetterOrDigit() }

    /** 두 글자열이 얼마나 비슷한지 0~1 (편집 거리 기반) */
    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return 1.0 - d[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /**
     * 읽은 줄과 설치된 앱 이름을 맞춘다.
     * - 줄 안에 앱 이름이 들어 있음 (예: "말로쓰기 설치됨")
     * - 줄이 앱 이름의 앞부분 (홈 화면에서 "Comet Kee…"처럼 잘린 경우, 4글자 이상)
     * - 글자 인식이 조금 틀려도 85% 이상 비슷함
     * apps: (패키지, 앱 이름). 찾은 패키지 목록을 돌려준다.
     */
    fun match(lines: List<String>, apps: List<Pair<String, String>>): List<String> {
        val ls = lines.map { norm(it) }.filter { it.length >= 2 }.distinct()
        val found = LinkedHashSet<String>()
        for ((pkg, label) in apps) {
            val n = norm(label)
            if (n.length < 2) continue
            val hit = ls.any { l ->
                (n.length >= 3 && l.contains(n)) ||
                    (l == n) ||
                    (l.length >= 4 && n.startsWith(l)) ||
                    (l.length >= 3 && n.length >= 3 && kotlin.math.abs(l.length - n.length) <= 3 && similarity(l, n) >= 0.85)
            }
            if (hit) found.add(pkg)
        }
        return found.toList()
    }
}
