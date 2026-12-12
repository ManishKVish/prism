# Cache threshold measurement

Date: 2026-12-12. Model: `openai/text-embedding-3-small`, 1536 dimensions, live
through OpenRouter. Same model the gateway uses.

## Why

The default `prism.cache.embedding.threshold` of **0.79** came from nine
hand-picked pairs. This page replaces that with 101 labelled pairs and shows
that 0.79 is not supported by the data.

## Method

`scripts/calibrate_cache_threshold.py` embeds 149 unique prompts and scores
every pair by cosine. Input is `"user: " + prompt`, because the gateway embeds
the conversation text, which starts with the role (`user: <text>`). Dropping
the prefix moves every score down by about 0.04 and does not change any
conclusion.

| Label | Pairs | Meaning |
|---|---|---|
| `pos` | 45 | the cached answer to the first prompt fully answers the second |
| `neg` | 51 | the second prompt needs a different answer, so a hit is wrong |
| `borderline` | 5 | debatable; reported, not used to fit |

Labels are my judgement, not user traffic. The negative set is deliberately
hard: many pairs differ by one word (`string` to `number`, `2018` to `2014`,
`locally` to `remote`). Real traffic has fewer such pairs, so real wrong-hit
rates are probably lower. That is an estimate, not a measurement.

Raw scores: `data/local/cache_calibration.csv` (not committed).

## Scores

| Class | min | p10 | median | mean | max |
|---|---|---|---|---|---|
| pos | 0.523 | 0.693 | 0.800 | 0.787 | 0.910 |
| neg | 0.116 | 0.387 | 0.622 | 0.617 | 0.939 |
| borderline | 0.630 | — | 0.763 | 0.749 | 0.834 |

AUC = **0.816**. A value of 1.0 would mean a threshold separates the classes;
0.5 is a coin toss.

## The classes overlap

The worst negatives score **above** most positives. Four cases make the point:

| Source prompt | Correct reword (pos) | Wrong pair (neg) |
|---|---|---|
| how do I delete a git branch locally | 0.871 | 0.904 (*remote*) |
| how do I install node on ubuntu | 0.835 | 0.869 (*windows*) |
| what is the difference between tcp and udp | 0.834 | 0.849 (*tcp vs ip*) |
| who won the 2018 world cup | 0.837 | 0.919 (*2014*) |

For these, the wrong pair scores higher than the right one. No threshold can
keep the right pair and drop the wrong one. The worst negative, `string to a
number` vs `number to a string`, scores **0.939** and has the same bag of words,
so a word-overlap guard does not catch it either.

## Operating points

| Threshold | Correct hits | Wrong hits |
|---|---|---|
| 0.75 | 33/45 (73%) | 10/51 (20%) |
| 0.79 (current) | 24/45 (53%) | 7/51 (14%) |
| 0.81 | 21/45 (47%) | 5/51 (10%) |
| 0.85 | 11/45 (24%) | 4/51 (8%) |
| 0.87 | 7/45 (16%) | 3/51 (6%) |
| 0.90 | 1/45 (2%) | 3/51 (6%) |
| 0.92 | 0/45 | 1/51 (2%) |

## Verdict

There is no threshold with a positive margin. The gap between the lowest
correct pair (0.523) and the highest wrong pair (0.939) is **-0.416**: the
classes are inverted, not separated.

- **0.79 is wrong.** It serves a wrong answer for 7 of 51 negatives (14%) and
  misses 21 of 45 correct rewords (53%). The nine pairs it was fitted on were
  the easy ones.
- **Best if the feature stays on: 0.87.** It keeps 16% of rewords and gets 6%
  of negatives wrong. It has no real margin: the closest negative is 0.0015
  below and the closest kept positive is 0.001 above.
- **0.90 or higher is honest on safety** but hits almost nothing (1 in 45), so
  it is not worth the 0.8 s embedding call.
- **Recommended: leave embeddings off** (the current default) until the design
  changes.

## What would fix it

The score is a weak signal for "same question?" on near-miss pairs. Options,
with the trade-off:

1. A second check on each candidate above 0.85, for example a small model that
   answers "do these need the same answer?". Reliable, but adds 300-800 ms and
   a paid call, which removes the speed win.
2. Keep the embedding only as a cheap filter and still call the model: hit rate
   stays honest, speed win goes away.
3. Stay with the word matcher at the per-key `similarity_threshold` plus the
   exact-match path, which costs nothing.

## Not checked

- Real traffic. These 101 pairs are mine.
- Other models. `text-embedding-3-large` may separate better; not measured.
