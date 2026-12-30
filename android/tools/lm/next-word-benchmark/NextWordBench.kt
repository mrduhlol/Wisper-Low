package com.wisperlow.mobile.keyboard.bench

import com.wisperlow.mobile.keyboard.EditorField
import com.wisperlow.mobile.keyboard.KeyboardEngine
import com.wisperlow.mobile.keyboard.Lexicon
import com.wisperlow.mobile.keyboard.TypingSession
import com.wisperlow.mobile.keyboard.lm.NgramModel
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

private const val SUGGESTIONS = 3
private const val TIMING_ROUNDS = 6
private const val PASSES_PER_ROUND = 16
private val WORD = Regex("[\\p{L}]+(?:['’][\\p{L}]+)*")

private data class Prompt(val slice: String, val prefix: String, val target: String)

private class PrefixField(private val text: String) : EditorField {
    override fun before(count: Int) = text.takeLast(count)
    override fun after(count: Int) = ""
    override fun setComposing(text: String): Unit = error("read-only benchmark editor")
    override fun commit(text: String): Unit = error("read-only benchmark editor")
    override fun finishComposing(): Unit = error("read-only benchmark editor")
    override fun deleteBefore(count: Int): Unit = error("read-only benchmark editor")
    override fun backspaceKey(): Unit = error("read-only benchmark editor")
    override fun batch(block: () -> Unit): Unit = error("read-only benchmark editor")
}

private data class Variant(
    val name: String,
    val vocabulary: Set<String>,
    val predict: (TypingSession) -> List<String>,
)

private fun readPrompts(file: File) = file.readLines().mapIndexedNotNull { index, line ->
    if (line.isBlank() || line.startsWith("#")) return@mapIndexedNotNull null
    val parts = line.split('\t')
    require(parts.size == 3 && parts.none(String::isBlank)) { "invalid benchmark line ${index + 1}" }
    val (slice, prefix, target) = parts
    require(target.none(Char::isWhitespace)) { "expected one target word on line ${index + 1}" }
    Prompt(slice, prefix, canonical(target))
}.also { prompts ->
    require(prompts.isNotEmpty() && prompts.distinct().size == prompts.size) { "invalid prompt set" }
}

private fun canonical(word: String) = word.replace('’', '\'').lowercase(Locale.ROOT)

private fun digest(file: File) =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

private fun fraction(count: Int, total: Int) =
    String.format(Locale.ROOT, "%d/%d (%.1f%%)", count, total, 100.0 * count / total)

private fun quantile(values: List<Long>, percentile: Int): Long =
    values.sorted()[(values.size * percentile + 99) / 100 - 1]

private fun micros(nanos: Long) = String.format(Locale.ROOT, "%.2f", nanos / 1000.0)

private fun latencyRange(rounds: List<List<Long>>, percentile: Int): String {
    val perRound = rounds.map { quantile(it, percentile) }.sorted()
    val median = (perRound[2] + perRound[3]) / 2
    return "${micros(median)} [${micros(perRound.first())}, ${micros(perRound.last())}]"
}

private fun session(prompt: Prompt) = TypingSession(PrefixField(prompt.prefix + " "), { null })

private fun score(variants: List<Variant>, sessions: List<TypingSession>) =
    variants.map { variant -> sessions.map(variant.predict) }

private fun printScores(prompts: List<Prompt>, variants: List<Variant>, expected: List<List<List<String>>>) {
    println("| Slice | Variant | Top 1 | Top 3 | Strip coverage | Vocabulary coverage |")
    println("| --- | --- | --- | --- | --- | --- |")
    val slices = prompts.indices.groupBy { prompts[it].slice } + ("All" to prompts.indices.toList())
    val predictions = expected.map { variant -> variant.map { picks -> picks.map(::canonical) } }
    for ((slice, indices) in slices) variants.forEachIndexed { variant, spec ->
        val words = predictions[variant]
        val top1 = indices.count { words[it].firstOrNull() == prompts[it].target }
        val top3 = indices.count { prompts[it].target in words[it] }
        val strips = indices.count { words[it].isNotEmpty() }
        val vocab = indices.count { prompts[it].target in spec.vocabulary }
        val metrics = listOf(top1, top3, strips, vocab).joinToString(" | ") { fraction(it, indices.size) }
        println("| $slice | ${spec.name} | $metrics |")
    }
}

fun main(args: Array<String>) {
    require(args.size == 3) { "usage: NextWordBenchKt HOLDOUT.tsv ASSET_DIR MODEL.wlm" }
    val (fixture, assets, artifact) = args.map(::File)
    val prompts = readPrompts(fixture)
    val dictionary = File(assets, "dict/en.txt")
    val additions = File(assets, "dict/en_modern.txt")
    val entries = Lexicon.merge(
        Lexicon.parse(dictionary.readLines().asSequence()),
        Lexicon.parse(additions.readLines().asSequence()),
    )
    val model = NgramModel.load(ByteBuffer.wrap(artifact.readBytes()))
    // The shape of the tap board only affects tap decoding and spelling correction.
    val unigram = KeyboardEngine.fromWordList(entries, emptyList())
    val contextual = KeyboardEngine.fromWordList(entries, emptyList(), model)
    val unigramWords = entries.map { (word, _) -> canonical(word) }.toSet()
    val modelWords = (0 until model.vocabulary.size).map { canonical(model.vocabulary.surface(it)) }.toSet()
    val variants = listOf(
        Variant("Word list", unigramWords) { unigram.predict(it.previousWord(), SUGGESTIONS) },
        Variant("WLM one word", modelWords) {
            val (previous, _) = it.predictionContext()
            contextual.predict(previous, SUGGESTIONS)
        },
        Variant("WLM two words", modelWords) {
            val (previous, earlier) = it.predictionContext()
            contextual.predictWithContext(previous, earlier, SUGGESTIONS)
        },
    )
    // Prepopulate the editor with the intended prefix, so taps and learning never affect a trial.
    val sessions = prompts.map(::session)
    val expected = score(variants, sessions)
    for (variant in variants) repeat(10) { sessions.forEach { variant.predict(it) } }

    val timings = List(variants.size) { mutableListOf<List<Long>>() }
    // Rotate and reverse the order so each variant runs in each position twice.
    repeat(TIMING_ROUNDS) { round ->
        val order = variants.indices.map { (it + round) % variants.size }
        for (index in if (round % 2 == 0) order else order.reversed()) {
            val samples = ArrayList<Long>(PASSES_PER_ROUND * sessions.size)
            repeat(PASSES_PER_ROUND) {
                sessions.forEachIndexed { prompt, session ->
                    val start = System.nanoTime()
                    val words = variants[index].predict(session)
                    samples += System.nanoTime() - start
                    check(words == expected[index][prompt]) { "suggestions changed during timing" }
                }
            }
            timings[index] += samples
        }
    }

    println("JDK ${System.getProperty("java.runtime.version")}")
    println("Fixture SHA-256 ${digest(fixture)}")
    println("Model SHA-256 ${digest(artifact)}")
    println("Dictionary SHA-256 ${digest(dictionary)}")
    println("Additions SHA-256 ${digest(additions)}")
    println()
    println("Designated reference per prompt")
    printScores(prompts, variants, expected)
    println()
    println("Warm latency in microseconds, median [min, max] of $TIMING_ROUNDS round percentiles.")
    println("| Variant | Calls | p50 | p95 |")
    println("| --- | --- | --- | --- |")
    variants.forEachIndexed { index, variant ->
        val rounds = timings[index]
        val calls = rounds.sumOf { it.size }
        println("| ${variant.name} | $calls | ${latencyRange(rounds, 50)} | ${latencyRange(rounds, 95)} |")
    }

    val boundaries = prompts.flatMap { prompt ->
        val sentence = "${prompt.prefix} ${prompt.target}"
        WORD.findAll(sentence).drop(1).map { next ->
            Prompt(prompt.slice, sentence.substring(0, next.range.first).trimEnd(), canonical(next.value))
        }.toList()
    }
    println()
    println("All inter-word boundaries in the same sentences (diagnostic)")
    printScores(boundaries, variants, score(variants, boundaries.map(::session)))
}
