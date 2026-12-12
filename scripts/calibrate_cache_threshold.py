"""Measure semantic-cache scores on a labelled set, and pick a threshold.

The gateway embeds the conversation text, which starts with the role, so every
prompt here is embedded as "user: <text>". The model and dimension come from
the same config the gateway uses.

Labels:
  pos  the cached answer to A fully answers B, so a hit is correct
  neg  B needs a different answer, so a hit would serve a wrong answer
  borderline  debatable; reported, but not used to fit the threshold

Run: python scripts/calibrate_cache_threshold.py [--plain]
  --plain drops the "user: " prefix, to show how much the prefix moves scores
Key: OPENROUTER_API_KEY from the environment or backend/.env.local
"""

from __future__ import annotations

import json
import math
import os
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ENV_FILE = ROOT / "backend" / ".env.local"
MODEL = os.environ.get("PRISM_CACHE_EMBEDDING_MODEL", "openai/text-embedding-3-small")
DIMENSIONS = int(os.environ.get("PRISM_CACHE_EMBEDDING_DIMENSIONS", "1536"))
URL = "https://openrouter.ai/api/v1/embeddings"
CURRENT = 0.79

POS = [
    ("capital of India", "what is India's capital city"),
    ("capital of India", "which city is the capital of India"),
    ("how do I reset my password", "steps to change my account password"),
    ("why is the sky blue", "what makes the sky look blue"),
    ("how does a hash map work", "explain how hash tables store keys"),
    ("who wrote hamlet", "who is the author of the play hamlet"),
    ("how do I install node on ubuntu", "steps to install nodejs on ubuntu linux"),
    ("what causes inflation", "why do prices go up over time"),
    ("how many people live in Tokyo", "what is Tokyo's population"),
    ("best way to learn python", "how should a beginner start learning python"),
    ("what is the difference between tcp and udp", "compare tcp vs udp protocols"),
    ("explain big o notation", "what does big o notation mean"),
    ("how do I center a div in css", "what css makes a div centered"),
    ("how do I convert a string to a number in java", "java parse int from a string"),
    ("what is the boiling point of water at sea level",
     "at what temperature does water boil at sea level"),
    ("symptoms of the flu", "how do I know if I have influenza"),
    ("how to make a sourdough starter", "steps to start a sourdough starter from scratch"),
    ("why do we dream", "what causes dreams at night"),
    ("what is a REST API", "explain restful apis"),
    ("how do I reverse a linked list", "algorithm to reverse a singly linked list"),
    ("what is the population of canada", "how many people live in canada"),
    ("difference between let and const in javascript", "should I use let or const in js"),
    ("how do I lower my blood pressure naturally",
     "ways to reduce high blood pressure without drugs"),
    ("what time zone is new york in", "which timezone does new york use"),
    ("how do I delete a git branch locally", "command to remove a local git branch"),
    ("what is machine learning", "explain ml in simple terms"),
    ("what is the safest way to store passwords",
     "how should passwords be hashed in a database"),
    ("how tall is mount everest", "what is everest's height in meters"),
    ("why is my phone battery draining fast",
     "what causes a phone battery to lose charge quickly"),
    ("what is compound interest", "how does interest on interest work"),
    ("how do I cook rice", "what is the right way to boil rice"),
    ("who won the 2018 world cup", "which country won the football world cup in 2018"),
    ("what is an ssl certificate", "what does a tls certificate do"),
    ("how do I speed up a slow sql query", "why is my database query slow"),
    ("what causes earthquakes", "why do earthquakes happen"),
    ("how many calories in an apple", "calorie content of one apple"),
    ("explain docker to me", "what is docker and what does it do"),
    ("how do I merge two dataframes in pandas", "joining dataframes with pandas"),
    ("what is the difference between ai and machine learning", "ai vs ml difference"),
    ("how long does it take to fly to mars", "travel time from earth to mars"),
    ("how do I make my code faster in python", "tips to speed up python code"),
    ("capital of australia", "what is the capital city of australia"),
    ("how do vaccines work", "what do vaccines do in the body"),
    ("what is a blockchain", "explain how blockchains work"),
    ("how do I fix a leaking faucet", "how do I repair a dripping tap"),
]

NEG = [
    ("capital of India", "capital of France"),
    ("capital of India", "what is the population of India"),
    ("how do I reset my password", "how do I reset my email address"),
    ("how do I reset my password", "how do I enable two factor authentication"),
    ("how do I reset my password", "how do I cancel my subscription"),
    ("how do I reset my password", "what is the weather in paris"),
    ("who wrote hamlet", "who wrote macbeth"),
    ("what is the difference between tcp and udp", "what is the difference between tcp and ip"),
    ("what is a REST API", "difference between rest and soap"),
    ("what is a REST API", "rest vs graphql"),
    ("what is a REST API", "what is an api key"),
    ("difference between let and const in javascript", "difference between var and let"),
    ("what is a database index", "what is a database transaction"),
    ("how many people live in Tokyo", "how many people live in Osaka"),
    ("what causes inflation", "what causes unemployment"),
    ("what causes inflation", "how do central banks set interest rates"),
    ("how do I install node on ubuntu", "how do I install node on windows"),
    ("what is the boiling point of water at sea level",
     "what is the boiling point of water on mount everest"),
    ("what is the boiling point of water", "what is the freezing point of water"),
    ("symptoms of the flu", "symptoms of covid"),
    ("symptoms of the flu", "best laptop for programming"),
    ("how do I reverse a linked list", "how do I reverse an array in java"),
    ("what is the population of canada", "what is the population of australia"),
    ("how do I lower my blood pressure naturally", "how do I lower my cholesterol"),
    ("what time zone is new york in", "what time zone is chicago in"),
    ("how do I delete a git branch locally", "how do I delete a remote git branch"),
    ("how tall is mount everest", "how tall is mount kilimanjaro"),
    ("how tall is mount everest", "how deep is the mariana trench"),
    ("why is my phone battery draining fast", "why is my laptop fan so loud"),
    ("what is compound interest", "what is simple interest"),
    ("how do I cook rice", "how do I cook pasta"),
    ("who won the 2018 world cup", "who won the 2014 world cup"),
    ("what is an ssl certificate", "what is an ssh key"),
    ("how do I speed up a slow sql query", "how do I write a sql join"),
    ("what causes earthquakes", "what causes volcanoes"),
    ("how many calories in an apple", "how many calories in a banana"),
    ("explain docker to me", "what is kubernetes"),
    ("explain docker to me", "recipe for pancakes"),
    ("how do I merge two dataframes in pandas", "how do I merge two dictionaries in python"),
    ("what is the difference between ai and machine learning",
     "difference between supervised and unsupervised learning"),
    ("how long does it take to fly to mars", "how long does it take to fly to the moon"),
    ("how do I make my code faster in python", "how do I read a large file in python"),
    ("capital of australia", "largest city in australia"),
    ("how do vaccines work", "how do antibiotics work"),
    ("what is a blockchain", "what is the price of bitcoin"),
    ("how do I fix a leaking faucet", "how do I fix a running toilet"),
    ("what is a message queue", "what is a stack data structure"),
    ("how do I center a div in css", "how do I center text in css"),
    ("explain big o notation", "explain recursion"),
    ("how do I convert a string to a number in java",
     "how do I convert a number to a string in java"),
    ("who is the president of the united states", "who is the vice president of the united states"),
]

BORDERLINE = [
    ("what is a database index", "why does a database index make reads faster"),
    ("what is a message queue", "why use a message queue"),
    ("how do I cook rice", "how long do I boil rice"),
    ("explain docker to me", "how do I run a container with docker"),
    ("what causes inflation", "why is inflation high right now"),
]


def api_key() -> str:
    key = os.environ.get("OPENROUTER_API_KEY", "").strip()
    if key:
        return key
    if ENV_FILE.exists():
        for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
            if line.startswith("OPENROUTER_API_KEY="):
                return line.split("=", 1)[1].strip().strip('"').strip("'")
    sys.exit("Set OPENROUTER_API_KEY, or put it in backend/.env.local")


def embed_all(texts: list[str], key: str, prefix: str) -> dict[str, list[float]]:
    """One call per chunk; OpenRouter takes a list of inputs."""
    vectors: dict[str, list[float]] = {}
    chunk = 48
    for start in range(0, len(texts), chunk):
        batch = texts[start:start + chunk]
        body = json.dumps({
            "model": MODEL,
            "input": [prefix + text for text in batch],
            "dimensions": DIMENSIONS,
        }).encode("utf-8")
        request = urllib.request.Request(URL, data=body, method="POST", headers={
            "Authorization": f"Bearer {key}",
            "Content-Type": "application/json",
        })
        with urllib.request.urlopen(request, timeout=60) as response:
            payload = json.loads(response.read().decode("utf-8"))
        for text, item in zip(batch, payload["data"]):
            vectors[text] = item["embedding"]
        print(f"  embedded {min(start + chunk, len(texts))}/{len(texts)}", flush=True)
    return vectors


def cosine(a: list[float], b: list[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    return dot / (na * nb) if na and nb else 0.0


def score_pairs(pairs, vectors):
    return [(cosine(vectors[a], vectors[b]), a, b) for a, b in pairs]


def summarise(name, scored):
    values = sorted(s for s, _, _ in scored)
    n = len(values)
    mean = sum(values) / n
    print(f"\n{name}: n={n} min={values[0]:.3f} p10={values[max(0, n // 10)]:.3f} "
          f"median={values[n // 2]:.3f} mean={mean:.3f} max={values[-1]:.3f}")


def auc(pos, neg) -> float:
    """P(a random positive scores above a random negative). 0.5 is a coin toss."""
    wins = 0.0
    for p, _, _ in pos:
        for n, _, _ in neg:
            wins += 1.0 if p > n else 0.5 if p == n else 0.0
    return wins / (len(pos) * len(neg))


def main() -> None:
    plain = "--plain" in sys.argv
    prefix = "" if plain else "user: "
    key = api_key()
    texts = sorted({t for pair in POS + NEG + BORDERLINE for t in pair})
    print(f"model={MODEL} dims={DIMENSIONS} prefix={prefix!r} unique texts={len(texts)}")
    vectors = embed_all(texts, key, prefix)

    pos = score_pairs(POS, vectors)
    neg = score_pairs(NEG, vectors)
    border = score_pairs(BORDERLINE, vectors)

    summarise("positive", pos)
    summarise("negative", neg)
    summarise("borderline", border)

    print("\nLowest positive pairs (these set the floor):")
    for s, a, b in sorted(pos)[:8]:
        print(f"  {s:.4f}  {a!r} -> {b!r}")
    print("\nHighest negative pairs (these set the ceiling):")
    for s, a, b in sorted(neg, reverse=True)[:8]:
        print(f"  {s:.4f}  {a!r} -> {b!r}")
    print("\nBorderline pairs:")
    for s, a, b in sorted(border, reverse=True):
        print(f"  {s:.4f}  {a!r} -> {b!r}")

    print(f"\nAUC = {auc(pos, neg):.3f}  (1.0 separates perfectly, 0.5 is chance)")

    if "--all" in sys.argv:
        out = ROOT / "data" / "local" / "cache_calibration.csv"
        out.parent.mkdir(parents=True, exist_ok=True)
        rows = [("pos", s, a, b) for s, a, b in sorted(pos, reverse=True)]
        rows += [("neg", s, a, b) for s, a, b in sorted(neg, reverse=True)]
        rows += [("borderline", s, a, b) for s, a, b in sorted(border, reverse=True)]
        with out.open("w", encoding="utf-8", newline="") as handle:
            handle.write("label,score,first,second\n")
            for label, s, a, b in rows:
                handle.write(f'{label},{s:.4f},"{a}","{b}"\n')
        print(f"wrote {out.relative_to(ROOT)}")

    print("\nOperating points: t | hit rate (tp/45) | wrong-hit rate (fp/51) | margin")
    for t in (0.75, 0.78, 0.79, 0.80, 0.81, 0.82, 0.85, 0.87, 0.90, 0.92):
        tp = sum(1 for s, _, _ in pos if s >= t)
        fp = sum(1 for s, _, _ in neg if s >= t)
        print(f"  {t:.2f} | {tp:2d}/45 ({tp / 45:5.0%}) | {fp:2d}/51 ({fp / 51:5.0%}) | "
              f"no score gap at this level")

    print("\nThreshold sweep (pos=n, neg=n, fp=wrong hits, fn=wasted misses):")
    best = None
    for step in range(0, 91):
        t = 0.50 + step * 0.005
        fp = sum(1 for s, _, _ in neg if s >= t)
        fn = sum(1 for s, _, _ in pos if s < t)
        # A wrong hit is worse than a miss: it answers the wrong question.
        cost = fp * 5 + fn
        if best is None or cost < best[0]:
            best = (cost, t, fp, fn)
        if abs(round(t, 2) * 100 - round(t, 3) * 100) < 1e-9 and step % 2 == 0:
            print(f"  t={t:.2f}  fp={fp:2d}  fn={fn:2d}  wrong-hit cost={fn + 5 * fp}")
    print(f"\nBest for cost = 5*fp + fn: t={best[1]:.3f} fp={best[2]} fn={best[3]}")

    lowest_pos = min(s for s, _, _ in pos)
    highest_neg = max(s for s, _, _ in neg)
    print(f"lowest positive={lowest_pos:.4f}  highest negative={highest_neg:.4f}  "
          f"gap={lowest_pos - highest_neg:.4f}")
    print(f"current threshold {CURRENT:.2f}: fn={sum(1 for s, _, _ in pos if s < CURRENT)} "
          f"fp={sum(1 for s, _, _ in neg if s >= CURRENT)}")
    if lowest_pos > highest_neg:
        mid = (lowest_pos + highest_neg) / 2
        print(f"separated: midpoint={mid:.3f} margin below={mid - highest_neg:.3f} "
              f"margin above={lowest_pos - mid:.3f}")
        second_lowest = sorted(s for s, _, _ in pos)[1]
        print(f"second lowest positive={second_lowest:.4f}; "
              f"midpoint margin below={second_lowest - highest_neg:.4f}")


if __name__ == "__main__":
    main()
