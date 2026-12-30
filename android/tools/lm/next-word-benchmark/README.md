# Offline English next-word benchmark

The frozen fixture has 96 original synthetic prompts. It balances 24 prompts
each across conversational texting, queries, rare words, and contextual
completions. The rare slice includes four invented names as vocabulary
coverage probes. Each case specifies the text before the cursor and a single
reference next word.

The word-list baseline, one-word WLM ablation, and two-word WLM use the same
prompts in the same order, a fresh keyboard state, and the same English
dictionary. The two WLM variants use the same artifact. The harness calls the
keyboard's prediction API with a read-only editor and bypasses tap entry so it
can measure next-word ranking independently of typing errors.

## Running the benchmark

Use a JDK 17 and a Kotlin JVM compiler. Supply the prediction-enabled
`keyboard-core.jar` and the WLM artifact from the build under evaluation.
The core JAR must expose `KeyboardEngine.predictWithContext` and
`TypingSession.predictionContext`. With those sources available, Gradle's
`:keyboard-core:jar` task produces the core JAR. A cached core JAR can run the
benchmark directly.

From the repository root, set `CORE` to the core JAR path and `WORK` to
an existing scratch directory:

```sh
BENCH=android/tools/lm/next-word-benchmark
ASSETS=android/app/src/main/assets
kotlinc "$BENCH/NextWordBench.kt" -classpath "$CORE" -jvm-target 17 \
  -include-runtime -d "$WORK/next-word-bench.jar"
java -XX:ActiveProcessorCount=2 -Xmx400m -cp "$WORK/next-word-bench.jar:$CORE" \
  com.wisperlow.mobile.keyboard.bench.NextWordBenchKt "$BENCH/holdout.tsv" \
  "$ASSETS" "$ASSETS/dict/en-predictions.wlm"
```

On Windows the Java classpath separator is a semicolon. The run prints
fixture, model, and dictionary hashes. For byte-for-byte matching, use the
same fixture line endings. Reference matching ignores case and treats curly
and straight apostrophes alike.

Top 1 and top 3 use every prompt as the denominator. Strip coverage counts
prompts with any suggestion. Vocabulary coverage counts reference words
present in the model's lexicon. The one listed reference is scored exactly.
Other plausible continuations receive no credit.

Timing includes reading the prefix context and ranking up to three words on
the host JVM. After ten warm-up passes per variant, it runs six
counterbalanced rounds with sixteen passes per round and checks that every
timed call returns the same results as the accuracy pass. It reports the
median and range of the six per-round p50 and p95 values. Android UI,
storage load, and model initialization are outside this timed path.

The all-boundaries diagnostic scores every word after the first word in
each of the same sentences. It includes grammatical words that seldom occur
as the designated references. These positions are correlated within each
sentence, and the diagnostic shares the same source texts as the main run.

## Overlap check

The Python 3.11+ audit searches each full prefix plus reference as contiguous
normalized tokens within each source row. The benchmark fixture was authored
and frozen before model scoring. Keep any corpus or counts in a scratch
directory.

```sh
python "$BENCH/check_overlap.py" "$BENCH/holdout.tsv" \
  "$WORK/eng_sentences.tsv.bz2" android/keyboard-core/src/eval/resources/en
```

The original model's historical training export is required to establish
exact disjointness against that model's training rows. The audit prints the
archive hash so a later export can be identified separately.

## Recorded result

The one-word ablation lost five top-three hits on the designated references
and 60 hits in the all-boundaries diagnostic.

### Designated references

| Slice | Word list top 1 / top 3 | One-word WLM top 1 / top 3 | Two-word WLM top 1 / top 3 |
| --- | --- | --- | --- |
| Texting | 0/24 / 0/24 | 3/24 / 5/24 | 7/24 / 7/24 |
| Queries | 0/24 / 0/24 | 1/24 / 2/24 | 1/24 / 2/24 |
| Rare words | 0/24 / 0/24 | 0/24 / 0/24 | 0/24 / 0/24 |
| Context | 0/24 / 0/24 | 3/24 / 7/24 | 7/24 / 10/24 |
| Total | 0.0% / 0.0% | 7.3% / 14.6% | 15.6% / 19.8% |

The word list returned a strip on 94/96 prompts and both WLM variants
returned one on 95/96. All three vocabularies covered 80/96 references,
including 8/24 in the rare-word slice. Every variant offered a strip and
covered all references in the other three slices.

### All inter-word boundaries

| Model | Top 1 | Top 3 | Strip coverage | Vocabulary coverage |
| --- | --- | --- | --- | --- |
| Word list | 12/775 (1.5%) | 83/775 (10.7%) | 769/775 (99.2%) | 753/775 (97.2%) |
| One-word WLM | 93/775 (12.0%) | 167/775 (21.5%) | 771/775 (99.5%) | 755/775 (97.4%) |
| Two-word WLM | 132/775 (17.0%) | 227/775 (29.3%) | 771/775 (99.5%) | 755/775 (97.4%) |

Two-word top-three results were 80/207 for texting, 63/202 for queries,
38/184 for sentences with rare references, and 46/182 for context. The
rare-sentence score includes ordinary words before the rare reference.

### Warm host latency

Windows, Intel Core i3-8130U, Temurin JDK 17.0.21.1, two active JVM processors.
Each variant recorded 9,216 calls. Median and range are in microseconds
across six round percentiles.

| Model | p50 median [min, max] | p95 median [min, max] |
| --- | --- | --- |
| Word list | 3.75 [3.50, 6.70] | 7.10 [4.90, 10.80] |
| One-word WLM | 63.80 [63.40, 69.60] | 5,201.10 [5,146.40, 5,340.90] |
| Two-word WLM | 82.80 [80.70, 88.20] | 6,846.50 [6,768.20, 6,967.30] |

The two scoring runs agreed on all designated-reference counts. Their
timing reflects the host process and its load. The results measure
authored English prompts with one reference per case.

A separate Java Flight Recorder run sampled the predictor most often in
candidate scoring, bigram row lookup, and candidate sorting. The latency
table uses the run without recording.

### Input identities

| Input | SHA-256 |
| --- | --- |
| Benchmark TSV | `87a85963721a2b7535c0c0538deefe91a24b019ade2df9f537801c378371f5ef` |
| Prediction-enabled core JAR | `f595856d15454c5a02095021dd23da8f24281ba6b05f03ed66dd64c9f0546288` |
| WLM file | `11190c9ed38ba439a3fa32ea7e2c85300915c5f2ccff3cbcfe6255f9935f62a7` |
| Base dictionary | `eb0599baaf01b1b58340ea8dcd4ed189c6264b44673164fea0e498228445163c` |
| Dictionary additions | `31aea8bc1eb7143ddae700874b3adb5b776a916a634b02ed1fff0fb7676b12d8` |
| December 26 Tatoeba English export | `97eeb4cdb9ea60c4c90501fbf50b39896e2effa99bf44690da876e5b74f83ebf` |

The overlap scan found zero matches in 890 existing simulator rows and
2,044,152 English rows in the December 26 export. The historical export used
for the WLM has SHA-256
`00e8f4618f4eadc799a55956af237ed70fdcbd7163151c81711971d71ef40302`.
That export was unavailable locally, so its exact row overlap remains
unverified. [Tatoeba English export listing](https://downloads.tatoeba.org/exports/per_language/eng/)

## Rare-word coverage audit

Two independently authored, frozen fixtures probe rare-word coverage. They are
not training inputs: `rare-validation.tsv` has 24 ordinary rare nouns and
`rare-test.tsv` has 24 rarer or more specialized terms. The same harness and
model artifacts above score both the one-word ablation and the two-word model.
The fixture hashes and target counts below are the identities for these runs.

| Fixture | Word-list target coverage | WLM target coverage | Word-list top 3 | WLM one-word top 3 | WLM two-word top 3 |
| --- | --- | --- | --- | --- | --- |
| Validation, 24 prompts | 20/24 | 18/24 | 0/24 | 0/24 | 0/24 |
| Test, 24 prompts | 5/24 | 6/24 | 0/24 | 0/24 | 0/24 |

Every in-vocabulary reference was also missed: 18/18 in validation and 6/6
in test for the WLM. That makes these failures a candidate-ranking limitation
as well as an OOV limitation. The broader all-boundaries diagnostics were
21.5% top 3 for the two-word model on validation and 14.1% on test; those
positions are correlated and mostly score ordinary words, so they do not
change the designated rare-target result.

The shipped model has 42,001 vocabulary entries including `<s>`; the training
recipe caps ordinary words at 42,000 before model compilation. The missing
references are demonstrably out of vocabulary, but the unavailable historical
training archive prevents distinguishing words absent from the source from
words removed by the cap. The keyboard's larger word list does not fix next-word
ranking: it covered 25/48 of these targets and still placed none in its top 3.

The bounded candidate comparison was the existing one-word context ablation.
It did not recover rare targets, so the two-word scorer remains unchanged. No
new corpus was trained because the pinned historical Tatoeba archive is absent;
using the current different export would not produce a controlled candidate.
The synthetic fixtures are original prompts, not claimed as a representative
typing corpus.

| Input | SHA-256 |
| --- | --- |
| Rare validation TSV | `06b44786078ee0f5c6964f5ad76d6ed66ed7cd6620bfbbe812fe3b4643160cbb` |
| Rare test TSV | `03c82cec676be80fb7987d88c7d8dd2f3f60413c5bca5267857f5bbf7033dd96` |
| WLM file | `11190c9ed38ba439a3fa32ea7e2c85300915c5f2ccff3cbcfe6255f9935f62a7` |
| Base dictionary | `eb0599baaf01b1b58340ea8dcd4ed189c6264b44673164fea0e498228445163c` |
| Dictionary additions | `31aea8bc1eb7143ddae700874b3adb5b776a916a634b02ed1fff0fb7676b12d8` |
