package com.fm.assistant

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {
    // একটা মডেল 404 দিলে পরেরটা চেষ্টা করবে। দরকার হলে এখানে নাম বদলান
    private val MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-2.5-flash-lite")

    private const val TRANSCRIBE_PROMPT =
        "Transcribe this audio exactly as spoken. The speaker may mix Bangla, English and Banglish " +
            "(Bangla written in English letters). Write Bangla speech in Bangla script and English speech " +
            "in English. Do not translate, do not answer, do not add anything. " +
            "If there is no clear human speech (only noise, music, breathing or silence), output exactly: [none]. " +
            "Output only the transcript."

    @Volatile
    private var working: String? = null

    private class ModelNotFound(msg: String) : RuntimeException(msg)
    private class Retryable(msg: String) : RuntimeException(msg)

    /** টেক্সট প্রশ্ন, JSON উত্তর */
    fun ask(apiKey: String, system: String, userText: String): String =
        generate(apiKey, system, JSONArray().put(JSONObject().put("text", userText)), true)

    /** কণ্ঠের অডিও (WAV) থেকে লেখা */
    fun transcribe(apiKey: String, wav: ByteArray): String {
        val parts = JSONArray()
            .put(JSONObject().put("text", TRANSCRIBE_PROMPT))
            .put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", "audio/wav")
                        .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))
                )
            )
        return generate(apiKey, null, parts, false).trim()
    }

    private fun generate(apiKey: String, system: String?, parts: JSONArray, json: Boolean): String {
        val order = listOfNotNull(working) + MODELS.filter { it != working }
        var lastError: RuntimeException? = null
        for (m in order) {
            for (attempt in 0 until 3) {
                try {
                    val out = call(m, apiKey, system, parts, json)
                    working = m
                    return out
                } catch (e: ModelNotFound) {
                    lastError = e
                    break
                } catch (e: Retryable) {
                    lastError = e
                    Thread.sleep(1500L * (attempt + 1))
                } catch (e: IOException) {
                    lastError = RuntimeException("নেটওয়ার্ক সমস্যা: ${e.message}")
                    Thread.sleep(1200L * (attempt + 1))
                }
            }
        }
        throw lastError ?: RuntimeException("কোনো মডেল পাওয়া যায়নি")
    }

    private fun call(model: String, apiKey: String, system: String?, parts: JSONArray, json: Boolean): String {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", apiKey)

        val gen = JSONObject().put("temperature", if (json) 0.3 else 0.0)
        if (json) gen.put("responseMimeType", "application/json")

        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", gen)
        if (system != null) {
            body.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
        }

        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (code == 404) throw ModelNotFound("মডেল $model পাওয়া যায়নি: ${text.take(200)}")
        if (code == 429 || code >= 500) throw Retryable("Gemini ব্যস্ত ($code), আবার চেষ্টা...")
        if (code !in 200..299) throw RuntimeException("Gemini ত্রুটি $code: ${text.take(300)}")

        val outParts = JSONObject(text)
            .getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until outParts.length()) {
            sb.append(outParts.getJSONObject(i).optString("text", ""))
        }
        return sb.toString()
    }
}
