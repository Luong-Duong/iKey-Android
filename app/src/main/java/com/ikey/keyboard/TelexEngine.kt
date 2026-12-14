package com.ikey.keyboard

/**
 * Pure Kotlin Vietnamese Telex input engine.
 * Zero Android dependencies so it can be unit-tested or reused anywhere.
 */
object TelexEngine {

    private enum class VowelShape {
        NONE,
        CIRCUMFLEX, // â, ê, ô
        BREVE,      // ă
        HORN        // ơ, ư
    }

    private enum class Tone(val index: Int) {
        NONE(0),
        ACUTE(1), // sắc (s)
        GRAVE(2), // huyền (f)
        HOOK(3),  // hỏi (r)
        TILDE(4), // ngã (x)
        DOT(5)    // nặng (j)
    }

    private data class VowelInfo(
        val base: Char,
        val shape: VowelShape,
        val tone: Tone,
        val isUpper: Boolean
    )

    // Each 6-char string maps Tone.index -> lowercase Vietnamese vowel
    private val vowelTable: Map<Pair<Char, VowelShape>, String> = mapOf(
        ('a' to VowelShape.NONE) to "aáàảãạ",
        ('a' to VowelShape.BREVE) to "ăắằẳẵặ",
        ('a' to VowelShape.CIRCUMFLEX) to "âấầẩẫậ",
        ('e' to VowelShape.NONE) to "eéèẻẽẹ",
        ('e' to VowelShape.CIRCUMFLEX) to "êếềểễệ",
        ('i' to VowelShape.NONE) to "iíìỉĩị",
        ('o' to VowelShape.NONE) to "oóòỏõọ",
        ('o' to VowelShape.CIRCUMFLEX) to "ôốồổỗộ",
        ('o' to VowelShape.HORN) to "ơớờởỡợ",
        ('u' to VowelShape.NONE) to "uúùủũụ",
        ('u' to VowelShape.HORN) to "ưứừửữự",
        ('y' to VowelShape.NONE) to "yýỳỷỹỵ"
    )

    private val reverseVowelMap: Map<Char, VowelInfo> = buildMap {
        for ((key, chars) in vowelTable) {
            val (base, shape) = key
            for (tone in Tone.values()) {
                val lowerCh = chars[tone.index]
                val upperCh = lowerCh.uppercaseChar()
                put(lowerCh, VowelInfo(base, shape, tone, isUpper = false))
                put(upperCh, VowelInfo(base, shape, tone, isUpper = true))
            }
        }
    }

    private val toneKeyMap: Map<Char, Tone> = mapOf(
        's' to Tone.ACUTE,
        'f' to Tone.GRAVE,
        'r' to Tone.HOOK,
        'x' to Tone.TILDE,
        'j' to Tone.DOT
    )

    /**
     * Processes a newly typed character against [currentWord] using Vietnamese Telex rules.
     * Returns the transformed word that should replace [currentWord].
     */
    fun process(currentWord: String, inputChar: Char): String {
        if (!inputChar.isLetter()) {
            return currentWord + inputChar
        }

        val lowerInput = inputChar.lowercaseChar()

        // 1. Handle 'd' -> 'đ' and undo 'đ' + 'd' -> 'dd'
        if (lowerInput == 'd') {
            handleDKey(currentWord, inputChar)?.let { return it }
        }

        // 2. Handle circumflex: aa->â, ee->ê, oo->ô and undo
        if (lowerInput == 'a' || lowerInput == 'e' || lowerInput == 'o') {
            handleCircumflexKey(currentWord, inputChar, lowerInput)?.let { return it }
        }

        // 3. Handle 'w': aw->ă, ow->ơ, uw->ư, uow->ươ, standalone/post-consonant w->ư, and undo
        if (lowerInput == 'w') {
            handleWKey(currentWord, inputChar)?.let { return it }
        }

        // 4. Handle 'z': remove tone mark
        if (lowerInput == 'z') {
            handleRemoveTone(currentWord, inputChar)?.let { return it }
        }

        // 5. Handle tone keys: s, f, r, x, j and undo on double-tap
        toneKeyMap[lowerInput]?.let { targetTone ->
            handleToneKey(currentWord, inputChar, targetTone)?.let { return it }
        }

        // 6. Default: append character and re-normalize tone placement if needed (e.g., "tóa" + 'n' -> "toán")
        val appended = currentWord + inputChar
        return normalizeTonePlacement(appended)
    }

    private fun handleDKey(word: String, inputChar: Char): String? {
        if (word.isEmpty()) return null

        val first = word[0]
        // Undo: 'đ' + 'd' -> 'dd' (preserving case of 'đ')
        if (first == 'đ' || first == 'Đ') {
            val restoredFirst = if (first == 'Đ') 'D' else 'd'
            return restoredFirst + word.substring(1) + inputChar
        }

        // Transform: leading 'd' + 'd' -> 'đ' (skip if already undone to "dd...")
        if (first.lowercaseChar() == 'd') {
            val alreadyUndone = word.length >= 2 && word[1].lowercaseChar() == 'd'
            if (!alreadyUndone) {
                val transformedFirst = if (first.isUpperCase()) 'Đ' else 'đ'
                return transformedFirst + word.substring(1)
            }
        }

        return null
    }

    private fun handleCircumflexKey(word: String, inputChar: Char, lowerInput: Char): String? {
        if (word.isEmpty()) return null

        val chars = word.toCharArray()
        val vowelIndices = findVowelIndices(chars)
        if (vowelIndices.isEmpty()) return null

        // Undo: if a circumflex vowel of the same base exists -> revert to plain + append inputChar
        for (idx in vowelIndices.reversed()) {
            val info = reverseVowelMap[chars[idx]] ?: continue
            if (info.base == lowerInput && info.shape == VowelShape.CIRCUMFLEX) {
                chars[idx] = composeVowel(info.base, VowelShape.NONE, info.tone, info.isUpper)
                return normalizeTonePlacement(String(chars) + inputChar)
            }
        }

        // Prevent re-converting immediately after undo (e.g., "aa" + 'a' -> "aaa")
        if (word.length >= 2 &&
            word[word.length - 1].lowercaseChar() == lowerInput &&
            word[word.length - 2].lowercaseChar() == lowerInput
        ) {
            return null
        }

        // Transform: find matching plain vowel -> add circumflex
        for (idx in vowelIndices.reversed()) {
            val info = reverseVowelMap[chars[idx]] ?: continue
            if (info.base == lowerInput && info.shape == VowelShape.NONE) {
                chars[idx] = composeVowel(info.base, VowelShape.CIRCUMFLEX, info.tone, info.isUpper)
                return normalizeTonePlacement(String(chars))
            }
        }

        return null
    }

    private fun handleWKey(word: String, inputChar: Char): String? {
        // Avoid re-converting immediately after undo (e.g., "ww")
        if (word.endsWith("w", ignoreCase = true)) {
            return null
        }

        val chars = word.toCharArray()
        val vowelIndices = findVowelIndices(chars)

        // Standalone or after consonants only -> 'ư' / 'Ư'
        if (vowelIndices.isEmpty()) {
            val uHorn = composeVowel('u', VowelShape.HORN, Tone.NONE, inputChar.isUpperCase())
            return word + uHorn
        }

        // Check for existing 'ươ' pair -> undo both to 'uo' + append inputChar
        val uoHornPair = findAdjacentVowelPair(chars, vowelIndices, 'u', VowelShape.HORN, 'o', VowelShape.HORN)
        if (uoHornPair != null) {
            val (uIdx, oIdx) = uoHornPair
            val uInfo = reverseVowelMap[chars[uIdx]]!!
            val oInfo = reverseVowelMap[chars[oIdx]]!!
            chars[uIdx] = composeVowel('u', VowelShape.NONE, uInfo.tone, uInfo.isUpper)
            chars[oIdx] = composeVowel('o', VowelShape.NONE, oInfo.tone, oInfo.isUpper)
            return normalizeTonePlacement(String(chars) + inputChar)
        }

        // Check for existing single ă / ơ / ư -> undo to plain + append inputChar
        for (idx in vowelIndices.reversed()) {
            val info = reverseVowelMap[chars[idx]] ?: continue
            if (info.shape == VowelShape.BREVE || info.shape == VowelShape.HORN) {
                chars[idx] = composeVowel(info.base, VowelShape.NONE, info.tone, info.isUpper)
                return normalizeTonePlacement(String(chars) + inputChar)
            }
        }

        // Check for 'uo' pair -> transform both to 'ươ' (e.g., "nguo" + w -> "ngươ")
        val uoPlainPair = findAdjacentVowelPair(chars, vowelIndices, 'u', VowelShape.NONE, 'o', VowelShape.NONE)
        if (uoPlainPair != null) {
            val (uIdx, oIdx) = uoPlainPair
            val uInfo = reverseVowelMap[chars[uIdx]]!!
            val oInfo = reverseVowelMap[chars[oIdx]]!!
            chars[uIdx] = composeVowel('u', VowelShape.HORN, uInfo.tone, uInfo.isUpper)
            chars[oIdx] = composeVowel('o', VowelShape.HORN, oInfo.tone, oInfo.isUpper)
            return normalizeTonePlacement(String(chars))
        }

        // Check for single plain 'a', 'o', or 'u' -> ă, ơ, ư
        for (idx in vowelIndices.reversed()) {
            val info = reverseVowelMap[chars[idx]] ?: continue
            if (info.shape == VowelShape.NONE) {
                val newShape = when (info.base) {
                    'a' -> VowelShape.BREVE
                    'o', 'u' -> VowelShape.HORN
                    else -> null
                }
                if (newShape != null) {
                    chars[idx] = composeVowel(info.base, newShape, info.tone, info.isUpper)
                    return normalizeTonePlacement(String(chars))
                }
            }
        }

        return null
    }

    private fun handleRemoveTone(word: String, inputChar: Char): String? {
        if (word.isEmpty()) return null
        val chars = word.toCharArray()
        var removed = false
        for (i in chars.indices) {
            val info = reverseVowelMap[chars[i]] ?: continue
            if (info.tone != Tone.NONE) {
                chars[i] = composeVowel(info.base, info.shape, Tone.NONE, info.isUpper)
                removed = true
            }
        }
        return if (removed) String(chars) else null
    }

    private fun handleToneKey(word: String, inputChar: Char, targetTone: Tone): String? {
        if (word.isEmpty()) return null
        val chars = word.toCharArray()
        val vowelIndices = findVowelIndices(chars)
        if (vowelIndices.isEmpty()) return null

        // Check current tone on the word
        var existingTone = Tone.NONE
        for (idx in vowelIndices) {
            val info = reverseVowelMap[chars[idx]] ?: continue
            if (info.tone != Tone.NONE) {
                existingTone = info.tone
                chars[idx] = composeVowel(info.base, info.shape, Tone.NONE, info.isUpper)
            }
        }

        // Undo: pressing the same tone key again removes tone and appends the key
        if (existingTone == targetTone) {
            return String(chars) + inputChar
        }

        val targetIdx = selectToneTargetIndex(chars, vowelIndices) ?: return null
        val targetInfo = reverseVowelMap[chars[targetIdx]] ?: return null
        chars[targetIdx] = composeVowel(targetInfo.base, targetInfo.shape, targetTone, targetInfo.isUpper)
        return String(chars)
    }

    /**
     * Re-places an existing tone mark if the syllable structure changed
     * (e.g., adding a final consonant: "tóa" + 'n' -> "toán", or adding a diacritic: "viét" + 'e' -> "viết").
     */
    private fun normalizeTonePlacement(word: String): String {
        if (word.isEmpty()) return word
        val chars = word.toCharArray()
        val vowelIndices = findVowelIndices(chars)
        if (vowelIndices.isEmpty()) return word

        var existingTone = Tone.NONE
        for (idx in vowelIndices) {
            val info = reverseVowelMap[chars[idx]] ?: continue
            if (info.tone != Tone.NONE) {
                existingTone = info.tone
                chars[idx] = composeVowel(info.base, info.shape, Tone.NONE, info.isUpper)
            }
        }

        if (existingTone == Tone.NONE) return word

        val targetIdx = selectToneTargetIndex(chars, vowelIndices) ?: return word
        val targetInfo = reverseVowelMap[chars[targetIdx]] ?: return word
        chars[targetIdx] = composeVowel(targetInfo.base, targetInfo.shape, existingTone, targetInfo.isUpper)
        return String(chars)
    }

    /**
     * Finds indices of active vowels in [chars], excluding glide 'u' in "qu-" and 'i' in "gi-"
     * when followed by another vowel.
     */
    private fun findVowelIndices(chars: CharArray): List<Int> {
        val rawVowels = mutableListOf<Int>()
        for (i in chars.indices) {
            if (reverseVowelMap.containsKey(chars[i])) {
                rawVowels.add(i)
            }
        }

        if (rawVowels.size > 1 && chars.size >= 2) {
            val c0 = chars[0].lowercaseChar()
            val c1Info = reverseVowelMap[chars[1]]
            val isQu = c0 == 'q' && c1Info?.base == 'u' && c1Info.shape == VowelShape.NONE
            val isGi = c0 == 'g' && c1Info?.base == 'i' && c1Info.shape == VowelShape.NONE
            if ((isQu || isGi) && rawVowels[0] == 1) {
                rawVowels.removeAt(0)
            }
        }

        return rawVowels
    }

    /**
     * Standard Vietnamese tone placement:
     * 1. Single vowel -> that vowel.
     * 2. Vowel with diacritic (ê, ô, ơ, ư, ă) -> prioritize it (for ươ, pick ơ).
     * 3. 3+ vowels -> middle vowel.
     * 4. 2 vowels -> 2nd vowel if there is a final consonant ("toán"), else 1st vowel ("hóa").
     */
    private fun selectToneTargetIndex(chars: CharArray, vowelIndices: List<Int>): Int? {
        if (vowelIndices.isEmpty()) return null
        if (vowelIndices.size == 1) return vowelIndices[0]

        // Priority 1: Vowels with circumflex, breve, or horn (ê, ô, ơ, ư, ă)
        val modifiedVowels = vowelIndices.filter { idx ->
            val info = reverseVowelMap[chars[idx]]
            info != null && info.shape != VowelShape.NONE
        }
        if (modifiedVowels.isNotEmpty()) {
            // If both 'ư' and 'ơ' are present (e.g., "người", "nước"), place tone on 'ơ'
            val oHorn = modifiedVowels.firstOrNull { idx ->
                val info = reverseVowelMap[chars[idx]]
                info?.base == 'o' && info.shape == VowelShape.HORN
            }
            return oHorn ?: modifiedVowels.last()
        }

        // Priority 2: 3 or more vowels -> middle vowel
        if (vowelIndices.size >= 3) {
            return vowelIndices[1]
        }

        // Priority 3: 2 plain vowels
        val firstIdx = vowelIndices[0]
        val secondIdx = vowelIndices[1]
        val hasFinalConsonant = secondIdx < chars.lastIndex
        return if (hasFinalConsonant) secondIdx else firstIdx
    }

    private fun findAdjacentVowelPair(
        chars: CharArray,
        vowelIndices: List<Int>,
        firstBase: Char,
        firstShape: VowelShape,
        secondBase: Char,
        secondShape: VowelShape
    ): Pair<Int, Int>? {
        for (i in 0 until vowelIndices.size - 1) {
            val idx1 = vowelIndices[i]
            val idx2 = vowelIndices[i + 1]
            if (idx2 != idx1 + 1) continue
            val info1 = reverseVowelMap[chars[idx1]] ?: continue
            val info2 = reverseVowelMap[chars[idx2]] ?: continue
            if (info1.base == firstBase && info1.shape == firstShape &&
                info2.base == secondBase && info2.shape == secondShape
            ) {
                return idx1 to idx2
            }
        }
        return null
    }

    private fun composeVowel(base: Char, shape: VowelShape, tone: Tone, isUpper: Boolean): Char {
        val group = vowelTable[base to shape]
            ?: vowelTable[base to VowelShape.NONE]
            ?: return if (isUpper) base.uppercaseChar() else base
        val lowerChar = group[tone.index]
        return if (isUpper) lowerChar.uppercaseChar() else lowerChar
    }
}
