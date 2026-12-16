package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.UpdateInfo

/**
 * Pure-Kotlin parser/validator for the `version.json` manifest published on
 * GitHub Releases. Kept free of android.* / org.json so it can be unit-tested
 * on the JVM without extra dependencies.
 */
object UpdateManifestParser {

    fun parse(json: String): Result<UpdateInfo> = runCatching {
        val root = MiniJsonParser(json).parseDocument()
        val obj = root as? Map<*, *>
            ?: throw IllegalArgumentException("Manifest root must be a JSON object")

        val rawVersionCode = obj["versionCode"]
            ?: throw IllegalArgumentException("Missing versionCode")
        val versionCodeLong = rawVersionCode as? Long
            ?: throw IllegalArgumentException("versionCode must be an integer")
        if (versionCodeLong <= 0L || versionCodeLong > Int.MAX_VALUE.toLong()) {
            throw IllegalArgumentException("versionCode out of range")
        }
        val versionCode = versionCodeLong.toInt()

        val versionName = requireNonEmptyString(obj, "versionName")
        val apkUrl = requireNonEmptyString(obj, "apkUrl")

        val releaseNotes = when (val value = obj["releaseNotes"]) {
            null -> ""
            is String -> value
            else -> throw IllegalArgumentException("releaseNotes must be a string")
        }

        val sha256 = when (val value = obj["sha256"]) {
            null -> throw IllegalArgumentException("Missing sha256")
            is String -> {
                if (!AppVersionPolicy.isValidSha256(value)) {
                    throw IllegalArgumentException("sha256 must be 64 hex characters")
                }
                value.lowercase()
            }
            else -> throw IllegalArgumentException("sha256 must be a string")
        }

        val expectedCode = AppVersionPolicy.versionCodeFor(versionName)
            ?: throw IllegalArgumentException("Invalid versionName format: $versionName")
        if (versionCode != expectedCode) {
            throw IllegalArgumentException(
                "versionCode $versionCode does not match versionName $versionName (expected $expectedCode)",
            )
        }
        if (!AppVersionPolicy.isTrustedApkUrl(apkUrl)) {
            throw IllegalArgumentException("apkUrl must use HTTPS on a trusted GitHub Releases host")
        }

        UpdateInfo(
            versionCode = versionCode,
            versionName = versionName,
            apkUrl = apkUrl,
            releaseNotes = releaseNotes,
            sha256 = sha256,
        )
    }

    private fun requireNonEmptyString(obj: Map<*, *>, key: String): String {
        val value = obj[key] as? String ?: throw IllegalArgumentException("$key must be a string")
        if (value.isBlank()) throw IllegalArgumentException("$key must not be blank")
        return value
    }
}

/**
 * Minimal strict JSON parser (objects, arrays, strings, numbers, booleans, null).
 * Returns LinkedHashMap/ArrayList/String/Long/Double/Boolean/null.
 */
internal class MiniJsonParser(private val source: String) {

    private var index = 0

    fun parseDocument(): Any? {
        skipWhitespace()
        if (index >= source.length) throw IllegalArgumentException("Empty JSON")
        val value = parseValue(0)
        skipWhitespace()
        if (index != source.length) throw IllegalArgumentException("Unexpected trailing content")
        return value
    }

    private fun parseValue(depth: Int): Any? {
        if (depth > MAX_DEPTH) throw IllegalArgumentException("JSON nesting too deep")
        skipWhitespace()
        if (index >= source.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (val ch = source[index]) {
            '{' -> parseObject(depth + 1)
            '[' -> parseArray(depth + 1)
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            else -> {
                if (ch == '-' || ch in '0'..'9') parseNumber()
                else throw IllegalArgumentException("Unexpected character '$ch' at $index")
            }
        }
    }

    private fun parseObject(depth: Int): Map<String, Any?> {
        expect('{')
        val result = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            index++
            return result
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') throw IllegalArgumentException("Expected object key at $index")
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue(depth)
            result[key] = value
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                '}' -> {
                    index++
                    return result
                }
                else -> throw IllegalArgumentException("Expected ',' or '}' at $index")
            }
        }
    }

    private fun parseArray(depth: Int): List<Any?> {
        expect('[')
        val result = ArrayList<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            index++
            return result
        }
        while (true) {
            result.add(parseValue(depth))
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                ']' -> {
                    index++
                    return result
                }
                else -> throw IllegalArgumentException("Expected ',' or ']' at $index")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val builder = StringBuilder()
        while (index < source.length) {
            val ch = source[index++]
            when (ch) {
                '"' -> return builder.toString()
                '\\' -> {
                    if (index >= source.length) throw IllegalArgumentException("Unterminated escape")
                    when (val escaped = source[index++]) {
                        '"' -> builder.append('"')
                        '\\' -> builder.append('\\')
                        '/' -> builder.append('/')
                        'b' -> builder.append('\b')
                        'f' -> builder.append('\u000C')
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        'u' -> {
                            if (index + 4 > source.length) throw IllegalArgumentException("Invalid unicode escape")
                            val hex = source.substring(index, index + 4)
                            if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                                throw IllegalArgumentException("Invalid unicode escape")
                            }
                            val code = hex.toInt(16)
                            builder.append(code.toChar())
                            index += 4
                        }
                        else -> throw IllegalArgumentException("Invalid escape '\\$escaped'")
                    }
                }
                else -> {
                    if (ch.code < 0x20) throw IllegalArgumentException("Unescaped control char in string")
                    builder.append(ch)
                }
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun parseNumber(): Any {
        val start = index
        if (peek() == '-') index++
        if (index >= source.length) throw IllegalArgumentException("Invalid number")
        if (source[index] == '0') {
            index++
        } else if (source[index] in '1'..'9') {
            while (index < source.length && source[index] in '0'..'9') index++
        } else {
            throw IllegalArgumentException("Invalid number at $start")
        }
        var isFloat = false
        if (index < source.length && source[index] == '.') {
            isFloat = true
            index++
            if (index >= source.length || source[index] !in '0'..'9') {
                throw IllegalArgumentException("Invalid fraction at $start")
            }
            while (index < source.length && source[index] in '0'..'9') index++
        }
        if (index < source.length && (source[index] == 'e' || source[index] == 'E')) {
            isFloat = true
            index++
            if (index < source.length && (source[index] == '+' || source[index] == '-')) index++
            if (index >= source.length || source[index] !in '0'..'9') {
                throw IllegalArgumentException("Invalid exponent at $start")
            }
            while (index < source.length && source[index] in '0'..'9') index++
        }
        val token = source.substring(start, index)
        return if (isFloat) {
            val d = token.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid number '$token'")
            if (!d.isFinite()) throw IllegalArgumentException("Number out of range '$token'")
            d
        } else {
            token.toLongOrNull() ?: throw IllegalArgumentException("Number out of range '$token'")
        }
    }

    private fun parseLiteral(literal: String, value: Any?): Any? {
        if (!source.startsWith(literal, index)) {
            throw IllegalArgumentException("Invalid literal at $index")
        }
        index += literal.length
        return value
    }

    private fun expect(ch: Char) {
        if (peek() != ch) throw IllegalArgumentException("Expected '$ch' at $index")
        index++
    }

    private fun peek(): Char? = if (index < source.length) source[index] else null

    private fun skipWhitespace() {
        while (index < source.length) {
            val ch = source[index]
            if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') index++ else break
        }
    }

    private companion object {
        const val MAX_DEPTH = 16
    }
}
