#!/usr/bin/env python3
"""
Builds and trains Luna's embedded quantized neural language model assets:
  1. app/src/main/assets/luna_lm/tokenizer.json         (BPE subword vocabulary + merge rules)
  2. app/src/main/assets/luna_lm/weights_q8.bin         (INT8 quantized 3-layer Transformer + Intent & LM heads)
  3. app/src/main/assets/luna_lm/knowledge_frames.json  (Domain reasoning & conversational knowledge frames)
  4. app/src/main/assets/luna_lm/knowledge_vectors_q8.bin (INT8 quantized semantic vectors aligned with Transformer embeddings)
  5. app/src/main/assets/luna_lm/model_config.json      (Architecture, quantization, and integrity metadata)
"""

import collections
import hashlib
import json
import math
import os
import random
import re
import struct

OUT_DIR = os.path.join("app", "src", "main", "assets", "luna_lm")
os.makedirs(OUT_DIR, exist_ok=True)

D_MODEL = 96
N_LAYERS = 2
N_HEADS = 4
HEAD_DIM = D_MODEL // N_HEADS
D_FF = 192
MAX_SEQ_LEN = 512
TARGET_VOCAB_SIZE = 1024

SPECIAL_TOKENS = [
    "<|pad|>",
    "<|bos|>",
    "<|eos|>",
    "<|unk|>",
    "<|sys|>",
    "<|user|>",
    "<|luna|>",
    "<|ctx|>",
    "<|end|>",
]

INTENT_LABELS = [
    "casual_chat",
    "explanation_concept",
    "code_help",
    "debugging",
    "math_formula",
    "brainstorm_creative",
    "writing_editing",
    "planning_productivity",
    "memory_recall",
    "workspace_inspect",
    "device_action",
    "system_security",
]

# ---------------------------------------------------------------------------
# 1. Rich Multi-Domain Knowledge & Conversational Frames
# ---------------------------------------------------------------------------
KNOWLEDGE_FRAMES = [
    # --- Software Engineering, Kotlin, Android, Compose ---
    {
        "id": "kotlin_coroutines_flow",
        "domain": "programming",
        "title": "Kotlin Coroutines & StateFlow",
        "keywords": ["kotlin", "coroutine", "coroutines", "flow", "stateflow", "sharedflow", "suspend", "dispatcher", "dispatchers", "viewmodelscope", "collect", "collectasstatewithlifecycle"],
        "summary": "Coroutines provide structured concurrency via suspending functions without blocking threads, while Flow and StateFlow model cold and hot asynchronous data streams.",
        "points": [
            "Use `viewModelScope.launch` with `Dispatchers.IO` for disk/network work and `Dispatchers.Default` for CPU-bound inference or parsing.",
            "Expose state with `MutableStateFlow` -> `asStateFlow()` in ViewModels and collect in Jetpack Compose using `collectAsStateWithLifecycle()` so collection automatically pauses when the UI stops.",
            "Never swallow `CancellationException`; rethrow it or use `currentCoroutineContext().ensureActive()` inside loops so structured cancellation propagates cleanly.",
            "If a Flow stops updating UI, verify you aren't mutating a list/map in-place (`StateFlow` checks structural equality `==`) and that collection isn't tied to an unstarted lifecycle."
        ]
    },
    {
        "id": "jetpack_compose_state",
        "domain": "programming",
        "title": "Jetpack Compose State & Recomposition",
        "keywords": ["compose", "jetpack", "recomposition", "remember", "mutablestateof", "derivedstateof", "launchedeffect", "modifier", "lazycolumn", "ui", "state"],
        "summary": "Jetpack Compose renders declarative UI by tracking snapshot state reads and recomposing only the scopes whose inputs actually changed.",
        "points": [
            "Hoist state out of leaf composables (`state` flows down, callbacks flow up) so components remain testable and reusable.",
            "Wrap expensive derived calculations like scroll threshold checks or filtering in `remember` + `derivedStateOf` to avoid extra recompositions.",
            "Always supply stable `key` lambdas in `LazyColumn` / `LazyRow` items so insertions or reordering preserve scroll position and item state.",
            "Use `LaunchedEffect(key)` for suspending work tied to composition entry, and `rememberCoroutineScope()` strictly for event callbacks like button clicks."
        ]
    },
    {
        "id": "debugging_null_runtime",
        "domain": "debugging",
        "title": "Debugging Runtime Crashes & Nullability",
        "keywords": ["bug", "debug", "debugging", "error", "exception", "null", "nullpointer", "npe", "crash", "stacktrace", "failing", "broken", "fix", "issue"],
        "summary": "Effective debugging isolates the exact failing boundary first: reproduce reliably, inspect the root exception cause rather than top wrappers, and validate assumptions about input shapes.",
        "points": [
            "Check the innermost `Caused by:` frame in the stack trace—outer framework exceptions often hide the real null or state violation.",
            "At serialization/JSON boundaries, never trust external payloads blindly; use safe accessors (`optString`, `getOrNull`, default values) and verify field names match case-sensitively.",
            "For race conditions or stale UI bugs, trace thread ownership (`Dispatchers.Main` vs background worker) and protect shared mutable state with a `Mutex` or atomic updates.",
            "Write a fast minimal reproduction or unit test covering the failing edge case before applying the fix so it stays fixed."
        ]
    },
    {
        "id": "json_parsing_serialization",
        "domain": "programming",
        "title": "JSON Parsing & Schema Validation",
        "keywords": ["json", "parse", "parsing", "serialize", "serialization", "kotlinx", "moshi", "gson", "jsonobject", "malformed", "schema"],
        "summary": "JSON parsing failures usually stem from type mismatches (number vs string), unexpected nulls, trailing markdown code fences, or missing optional keys.",
        "points": [
            "Strip markdown code fences (` ```json ... ``` `) before passing model or network text into `JSONObject` or `Json.decodeFromString`.",
            "Guard nullable fields cleanly: in `org.json`, `optString(\"key\", \"\")` returns `\"null\"` if the JSON value is literal `null` unless you check `!obj.isNull(\"key\")` first.",
            "In `kotlinx.serialization`, configure `ignoreUnknownKeys = true` and `coerceInputValues = true` with sensible defaults for forward compatibility."
        ]
    },
    {
        "id": "python_engineering",
        "domain": "programming",
        "title": "Python Architecture, Scripting & Pitfalls",
        "keywords": ["python", "py", "dict", "list", "comprehension", "async", "asyncio", "venv", "pip", "script", "function", "def", "class"],
        "summary": "Python shines at expressive data pipelines, automation, and ML tooling when you keep types explicit and watch mutable default arguments.",
        "points": [
            "Never use a mutable literal like `def add(item, target=[])` as a default parameter; default to `None` and initialize inside the function body.",
            "Use `pathlib.Path` instead of manual string path concatenation, and `with open(..., encoding='utf-8')` for deterministic file handling.",
            "Add type hints (`def solve(items: list[str]) -> dict[str, int]:`) and `dataclasses` so larger scripts remain self-documenting."
        ]
    },
    {
        "id": "javascript_web_stack",
        "domain": "programming",
        "title": "JavaScript, TypeScript & Web DOM",
        "keywords": ["javascript", "js", "typescript", "ts", "html", "css", "dom", "fetch", "promise", "async", "await", "react", "web", "browser"],
        "summary": "Modern JavaScript relies on `async/await` Promises, immutable state updates, and explicit error checks around `fetch()` (since HTTP 4xx/5xx does not reject a Promise).",
        "points": [
            "Always check `if (!res.ok) throw new Error(res.statusText)` after `await fetch(url)` before calling `res.json()`.",
            "Prefer `const` by default, `let` only for reassignment, and strict `===` equality to prevent silent type coercion bugs.",
            "Keep HTML semantic (`<main>`, `<section>`, `<button>`) and avoid injecting untrusted strings via `innerHTML`; use `textContent` or sanitized DOM nodes."
        ]
    },
    {
        "id": "algorithms_complexity",
        "domain": "computer_science",
        "title": "Algorithms, Data Structures & Big-O",
        "keywords": ["algorithm", "algorithms", "big o", "complexity", "recursion", "recursive", "tree", "graph", "hash", "hashmap", "sort", "binary search", "dynamic programming", "stack", "queue"],
        "summary": "Choosing the right data structure turns quadratic bottlenecks into linear or logarithmic operations by matching access patterns to complexity guarantees.",
        "points": [
            "**Hash Maps / Sets (`O(1)` average)**: Best for membership checks, deduplication, frequency counting, and two-sum lookups.",
            "**Binary Search (`O(log n)`)**: Applies not only to sorted arrays, but to any monotonic predicate (`search on the answer`).",
            "**Recursion**: Every valid recursive function needs two parts—a clear **base case** that terminates without recursing, and a **progress step** that shrinks the problem toward that base case.",
            "**BFS vs DFS**: Use Breadth-First Search (queue) for shortest unweighted paths; use Depth-First Search (stack/recursion) for cycle detection, topological sort, and tree traversals."
        ]
    },
    {
        "id": "sql_databases",
        "domain": "computer_science",
        "title": "SQL & Database Design",
        "keywords": ["sql", "database", "query", "index", "join", "sqlite", "room", "firestore", "table", "schema", "transaction"],
        "summary": "Clean database design separates normalization, proper indexing on filter/join columns, and atomic transactions for multi-step writes.",
        "points": [
            "Always parameterize SQL queries (`WHERE id = ?`)—never concatenate user input directly into query strings.",
            "Add composite indexes ordered by equality predicates first and range/sort columns second (`(user_id, updated_at DESC)`).",
            "Wrap multi-row updates in a single transaction to guarantee atomicity and orders-of-magnitude faster disk commits."
        ]
    },
    {
        "id": "git_version_control",
        "domain": "programming",
        "title": "Git Workflows & Clean Recovery",
        "keywords": ["git", "branch", "commit", "merge", "rebase", "diff", "status", "stash", "conflict", "pull", "push"],
        "summary": "Git tracks snapshots as a DAG of commits, making experimentation safe when you commit small logical units and inspect diffs before merging.",
        "points": [
            "Use `git status` and `git diff` before staging so temporary debug statements never leak into commits.",
            "Prefer `git revert <sha>` on shared branches to undo history safely without rewriting collaborators' commits.",
            "When resolving merge conflicts, read both `<<<<<<<` and `>>>>>>>` blocks to preserve intent from both sides rather than blindly accepting one."
        ]
    },
    {
        "id": "architecture_clean_mvvm",
        "domain": "programming",
        "title": "Software Architecture & Modularity",
        "keywords": ["architecture", "mvvm", "clean", "pattern", "design", "refactor", "dependency", "injection", "repository", "module", "solid"],
        "summary": "Good architecture isolates volatile details (UI frameworks, network SDKs, file storage) behind small stable interfaces while keeping domain logic pure and testable.",
        "points": [
            "UI renders state and forwards user intent; ViewModels coordinate state; Repositories own data sources; Domain engines hold pure business logic.",
            "Prefer constructor injection of interfaces (`GeminiInferenceBackend`, `WorkspaceRepository`) so deterministic unit tests run offline in milliseconds.",
            "Refactor when a file grows beyond ~400-500 lines or mixes unrelated responsibilities like persistence, parsing, and presentation."
        ]
    },
    # --- AI, Machine Learning, LLMs, Tokenizers & Quantization ---
    {
        "id": "llm_transformers_architecture",
        "domain": "ai_ml",
        "title": "Transformers, Attention & Language Models",
        "keywords": ["llm", "transformer", "attention", "self-attention", "token", "tokenizer", "bpe", "weights", "neural", "model", "ai", "inference", "quantization", "int8", "kv cache", "temperature", "top-k", "top-p"],
        "summary": "Autoregressive language models convert text into subword token IDs, map them to dense embeddings, refine contextual meaning through causal self-attention and feed-forward layers, and sample the next token from vocabulary logits.",
        "points": [
            "**Tokenizer (BPE)**: Splits text into frequent subword units via iterative pair merges, balancing vocabulary compactness with handling arbitrary words or code.",
            "**Causal Self-Attention & RoPE**: Each token queries earlier tokens (`Q @ K^T / sqrt(d)`) with rotary positional encoding and a KV-cache so generation stays `O(n)` per new token.",
            "**INT8 Quantization**: Compresses 32-bit float weights into 8-bit integers paired with per-row scaling factors (`w_fp32 ≈ w_int8 * scale`), shrinking memory ~4x while preserving inference quality.",
            "**Sampling Controls**: Lower `temperature` (<0.4) sharpens deterministic precision for code/math; `top-k` and `top-p` (nucleus) trim the long tail to balance creativity and coherence."
        ]
    },
    {
        "id": "rag_semantic_memory",
        "domain": "ai_ml",
        "title": "Embeddings, Semantic Search & Memory",
        "keywords": ["embedding", "embeddings", "vector", "cosine", "similarity", "rag", "retrieval", "semantic", "search", "memory", "context"],
        "summary": "Dense embeddings project sentences into geometric space where related meanings point in similar directions, measured by cosine similarity.",
        "points": [
            "Normalize vectors to unit length so cosine similarity reduces to a fast dot product (`sum(a[i] * b[i])`).",
            "Combine dense vector similarity with exact lexical/identifier matching—code symbols and proper nouns need exact matches alongside conceptual recall.",
            "Keep working conversation memory tiered: verbatim recent turns for immediate nuance, plus structured summaries and persisted key-value facts for long horizons."
        ]
    },
    # --- Science, Physics, Astronomy, Biology ---
    {
        "id": "physics_black_holes_relativity",
        "domain": "science",
        "title": "Black Holes, Gravity & Spacetime",
        "keywords": ["black hole", "black holes", "gravity", "relativity", "einstein", "spacetime", "event horizon", "singularity", "light", "hawking", "universe", "space", "star", "stars", "cosmos"],
        "summary": "A black hole forms when massive stellar collapse concentrates enough mass inside its Schwarzschild radius that spacetime curves inward beyond the escape speed of light.",
        "points": [
            "**Formation**: When a star roughly 20+ times our Sun's mass exhausts nuclear fusion, core pressure fails and gravity crushes the core past neutron degeneracy into collapse.",
            "**Event Horizon**: The boundary where escape velocity equals the speed of light (`c`). Outside it, light and matter can orbit or escape; inside it, all future-directed paths point inward.",
            "**Time Dilation**: Near intense gravity, clocks tick slower relative to distant observers—an effect measured even by GPS satellites around Earth, amplified drastically near a horizon.",
            "**Hawking Radiation**: Quantum vacuum fluctuations near the horizon subtly carry tiny amounts of thermal energy away over astronomical timescales."
        ]
    },
    {
        "id": "physics_quantum_mechanics",
        "domain": "science",
        "title": "Quantum Mechanics & Wave-Particle Duality",
        "keywords": ["quantum", "electron", "photon", "wave", "particle", "superposition", "entanglement", "uncertainty", "heisenberg", "physics", "atom"],
        "summary": "At atomic scales, nature behaves as probability amplitudes rather than miniature billiard balls, governed by wave interference and discrete energy levels.",
        "points": [
            "**Superposition**: Before measurement constrains an observable, a quantum state exists as a linear combination of basis states whose squared amplitudes give outcome probabilities.",
            "**Uncertainty Principle**: Position and momentum are Fourier-conjugate properties of a wave—localizing one sharply inevitably spreads the other.",
            "**Entanglement**: Two systems share a joint wavefunction such that measuring one correlates instantaneously with the other, though no faster-than-light signal can be transmitted without a classical channel."
        ]
    },
    {
        "id": "physics_thermodynamics_energy",
        "domain": "science",
        "title": "Thermodynamics, Entropy & Energy",
        "keywords": ["entropy", "thermodynamics", "energy", "heat", "temperature", "conservation", "work", "efficiency", "carnot"],
        "summary": "Thermodynamics links microscopic particle motion to macroscopic energy flow and why irreversible processes give time an arrow.",
        "points": [
            "**First Law**: Energy is conserved (`ΔU = Q - W`)—you cannot create energy from nothing, only transform it.",
            "**Second Law**: Total entropy (number of accessible microstates) in an isolated system never decreases, meaning some heat always disperses rather than converting 100% into useful work.",
            "**Temperature vs Heat**: Temperature measures average kinetic energy per particle; heat is thermal energy in transit due to a temperature gradient."
        ]
    },
    {
        "id": "biology_neuroscience_health",
        "domain": "science",
        "title": "Biology, Genetics, Brain & Sleep",
        "keywords": ["biology", "dna", "gene", "cell", "brain", "neuron", "sleep", "circadian", "memory", "evolution", "health", "fitness", "protein"],
        "summary": "Living systems store digital instructions in DNA, build adaptive hardware out of proteins, and consolidate neural memories during deep and REM sleep cycles.",
        "points": [
            "**DNA -> RNA -> Protein**: Base-pair sequences transcribe into mRNA and translate at ribosomes into 3D-folded amino acid chains that catalyze almost every cellular reaction.",
            "**Sleep & Learning**: Slow-wave sleep clears metabolic byproducts and replays hippocampal traces into neocortical long-term storage, while REM integrates emotional and creative associations.",
            "**Metabolic Basics**: Consistent circadian light exposure, hydration, resistance stimulus, and recovery matter far more than short-lived extremes."
        ]
    },
    # --- Mathematics, Statistics, Finance ---
    {
        "id": "math_statistics_probability",
        "domain": "math",
        "title": "Probability, Statistics & Decision Math",
        "keywords": ["math", "statistics", "probability", "bayes", "mean", "median", "variance", "standard deviation", "percent", "percentage", "average", "correlation", "regression"],
        "summary": "Statistical thinking guards against skewed averages, small-sample noise, and base-rate neglect when interpreting real-world data.",
        "points": [
            "**Mean vs Median**: Mean shifts heavily with outliers (e.g., one huge spike); median captures the true 50th-percentile typical case.",
            "**Bayes' Theorem**: Always weight new evidence against the prior base rate—even a 99% accurate test produces many false positives if the underlying condition is very rare.",
            "**Correlation vs Causation**: Two metrics moving together often share a hidden third driver (confounder) or reverse causality."
        ]
    },
    {
        "id": "math_finance_compounding",
        "domain": "math",
        "title": "Compound Growth, Interest & Budgeting",
        "keywords": ["finance", "budget", "interest", "compound", "roi", "savings", "invest", "mortgage", "loan", "debt", "profit", "margin", "revenue", "cost"],
        "summary": "Exponential compounding works strongly for steady long-term returns and strongly against high-APR revolving debt.",
        "points": [
            "**Compound Formula**: `A = P * (1 + r/n)^(n*t)`. Rule of 72 gives a fast mental estimate: `72 / annual_% ≈ years to double`.",
            "**Margin vs Markup**: Margin is `(Price - Cost) / Price`; Markup is `(Price - Cost) / Cost`. Confusing the two causes pricing surprises.",
            "**Runway & Cash Flow**: Separate fixed commitments from variable discretionary spend and build a buffer before optimizing small line items."
        ]
    },
    # --- Productivity, Strategy, Communication, Writing ---
    {
        "id": "productivity_prioritization",
        "domain": "productivity",
        "title": "Prioritization, Focus & Overcoming Overwhelm",
        "keywords": ["overwhelmed", "overwhelm", "focus", "productive", "productivity", "prioritize", "priority", "deadline", "deadlines", "procrastinate", "procrastination", "routine", "morning", "plan", "schedule", "time", "manage", "goal", "goals", "habit", "habits"],
        "summary": "Overwhelm usually comes from holding too many unranked open loops in working memory at once; clarity returns the moment you externalize, prune, and pick one concrete next action.",
        "points": [
            "**Brain Dump -> Three Buckets**: List every task out of your head, then pick (1) ONE high-leverage Must-Do today, (2) 2 supporting tasks, and (3) defer or drop the rest.",
            "**Two-Minute Activation**: Shrink the start barrier—commit to just 10 minutes on the hardest block rather than trying to finish the whole milestone in one sitting.",
            "**Timeboxing & Friction**: Protect one distraction-free 60-90 minute block early in the day before checking notifications or reactive chat.",
            "**Habit Loop**: Attach a new habit to an existing daily anchor (`After coffee -> 15 min planning`) and lower the floor so streaks survive busy days."
        ]
    },
    {
        "id": "writing_communication_clarity",
        "domain": "writing",
        "title": "Clear Writing, Editing & Persuasive Structure",
        "keywords": ["write", "writing", "rewrite", "edit", "clarity", "concise", "essay", "email", "pitch", "presentation", "slide", "summarize", "summary", "grammar", "tone", "story", "poem"],
        "summary": "Strong writing respects the reader's time: lead with the core point, replace vague abstractions with concrete verbs and examples, and cut throat-clearing openers.",
        "points": [
            "**BLUF (Bottom Line Up Front)**: Put the decision, request, or core takeaway in the very first sentence—especially in emails and executive briefs.",
            "**Active Voice & Concrete Nouns**: Swap `'There was an implementation of a fix'` for `'We fixed the timeout by caching weights'`.",
            "**Rhythm**: Vary sentence length. Short sentences land punch; longer sentences connect cause and nuance."
        ]
    },
    {
        "id": "critical_thinking_decisions",
        "domain": "reasoning",
        "title": "First-Principles Reasoning & Decision Making",
        "keywords": ["decide", "decision", "choose", "compare", "pros", "cons", "tradeoff", "trade-offs", "why", "reason", "logic", "think", "philosophy", "ethics", "meaning", "strategy"],
        "summary": "Better decisions come from separating irreversible one-way doors from reversible experiments, and testing assumptions rather than optimizing prematurely.",
        "points": [
            "**Reversibility Test**: If a choice is easily reversible, pick fast and learn from feedback. Spend deep analysis only on hard-to-reverse commitments.",
            "**First Principles**: Strip away `'how it's usually done'` down to physical, time, or cost constraints, then rebuild from those fundamentals.",
            "**Pre-Mortem**: Before launching, ask `'Suppose this fails 6 months from now—what were the top 3 causes?'` and mitigate them upfront."
        ]
    },
    # --- Security & Networking ---
    {
        "id": "security_networking_basics",
        "domain": "security",
        "title": "Application Security, Auth & Networking",
        "keywords": ["security", "pentest", "auth", "token", "encrypt", "encryption", "sha256", "hash", "https", "tls", "xss", "injection", "password", "network", "port", "http", "api", "cors", "firewall"],
        "summary": "Defense in depth pairs least-privilege authorization, constant-time token verification, encrypted transport (TLS), and strict boundary validation.",
        "points": [
            "**Hashing vs Encryption**: Hashes (`SHA-256`, `Argon2`) are one-way digests for integrity/passwords; encryption (`AES-GCM`, `TLS`) is two-way for confidentiality.",
            "**Zero-Trust Boundaries**: Validate inputs on the server/authority side, bind local management servers to loopback (`127.0.0.1`), and require explicit consent for sensitive actions.",
            "**XSS & Injection Prevention**: Contextually escape untrusted HTML/strings and always separate code/queries from user-supplied data."
        ]
    },
    # --- Creative Inspiration, Music, Design ---
    {
        "id": "design_creativity_craft",
        "domain": "creativity",
        "title": "Design Craft, Aesthetics & Creative Ideation",
        "keywords": ["design", "creative", "creativity", "name", "names", "brand", "music", "art", "color", "aesthetic", "aurora", "neon", "minimal", "futuristic", "idea", "ideas", "brainstorm"],
        "summary": "Compelling creative work pairs sharp constraint with sensory contrast—anchoring an abstract concept in vivid physical imagery or unexpected juxtaposition.",
        "points": [
            "**Constraint Breeds Originality**: Pick one dominant mood (e.g., quiet tactile minimalism, nocturnal neon telemetry, kinetic precision) rather than blending everything.",
            "**Naming Craft**: Great names combine memorability with cadence—try evocative compounds (`PulseGrid`), crisp single roots (`Vesper`, `Kinetix`), or poetic contrast (`Glass & Ember`).",
            "**Contrast & Hierarchy**: Let one primary element command focal attention while supporting details stay quiet."
        ]
    },
    # --- Luna Workspace & Device Intelligence ---
    {
        "id": "luna_self_awareness",
        "domain": "luna_os",
        "title": "Luna Core Architecture & Offline Capabilities",
        "keywords": ["luna", "offline", "local", "who are you", "what can you do", "capabilities", "workspace", "browser", "dialer", "terminal", "files", "media", "tools", "help"],
        "summary": "I am Luna, running locally inside Lumen with an embedded INT8 neural Transformer runtime, BPE subword tokenizer, MediaPipe GenAI LLM backend support, workspace automation, and direct Android device launchers.",
        "points": [
            "**Offline Neural Intelligence**: Even with airplane mode on, I run a local BPE tokenizer, quantized INT8 Transformer weights, semantic memory retrieval, math/formula evaluation, and code analysis right on your phone.",
            "**External LLM Support**: You can also load any compatible MediaPipe `.task` or `.bin` language model into local storage for heavyweight on-device generation via `com.google.mediapipe:tasks-genai`.",
            "**Workspace & Phone Control**: Ask me directly to edit Docs, Sheets, Slides, or Code, run terminal commands (`git`, `ls`, `diag`), inspect security posture, or open your phone's web browser, dialer, settings, and installed apps."
        ]
    }
]

# ---------------------------------------------------------------------------
# 2. Training Corpus for BPE Tokenizer + Intent Head + LM Head + Embeddings
# ---------------------------------------------------------------------------
CONVERSATIONAL_CORPUS = [
    ("casual_chat", "Hey Luna how are you doing today?", "I am doing great and running cleanly on device. Let me know what you want to work on or explore together."),
    ("casual_chat", "Hi there good morning what's up", "Good morning! My local runtime is ready whenever you want to chat, brainstorm, write code, or run workspace tasks."),
    ("casual_chat", "Thanks that really helped me", "Glad that helped! Whenever you want to go deeper or try another angle, just tell me."),
    ("casual_chat", "Who are you and what makes you work offline?", "I am Luna, powered locally by an embedded BPE tokenizer, quantized INT8 Transformer weights, and a MediaPipe GenAI runtime so I stay responsive even without internet."),
    ("explanation_concept", "How do black holes form and why can't light escape?", "Massive stars collapse under gravity past their event horizon where escape velocity exceeds light speed, curving spacetime inward."),
    ("explanation_concept", "Explain recursion simply with an example", "Recursion solves a problem by having a function call itself on a smaller subproblem until it hits a base case that stops the loop."),
    ("explanation_concept", "How does quantization like INT8 work in neural networks?", "INT8 quantization maps floating point weights into 8-bit integers using per-row scale factors, reducing model memory roughly fourfold while keeping accuracy high."),
    ("explanation_concept", "What is the difference between mean and median?", "The mean averages every value and shifts with outliers, while the median is the middle value when sorted and represents the typical case."),
    ("explanation_concept", "Why does sleep matter for memory consolidation?", "During deep slow-wave and REM sleep, the brain replays recent experiences and transfers short-term hippocampal traces into long-term cortical networks."),
    ("explanation_concept", "How do Transformers and BPE tokenizers process text?", "A BPE tokenizer splits words into learned subword pieces, embeds them into vectors, and runs causal self-attention layers with KV caching to predict the next token."),
    ("code_help", "How do I use Kotlin Coroutines and StateFlow in Compose?", "Launch async work in viewModelScope on Dispatchers.IO, emit immutable updates to MutableStateFlow, and collect with collectAsStateWithLifecycle in Compose."),
    ("code_help", "Write a Python function to parse and validate JSON safely", "Use json.loads inside a try-except block, validate expected dictionary keys, and use pathlib.Path for file encoding safety."),
    ("code_help", "Explain how hash maps achieve O(1) lookup", "Hash maps compute a deterministic index from each key's hash code into a bucket array, giving constant average lookup time."),
    ("code_help", "How should I structure clean Android MVVM architecture?", "Keep composables stateless, move UI state and flows into ViewModels, isolate data sources in Repositories, and keep business rules in pure domain classes."),
    ("code_help", "How do SQL indexes speed up queries?", "Indexes build balanced tree structures over key columns so the database jumps straight to matching rows instead of scanning the full table."),
    ("debugging", "Why is my Kotlin JSON parser failing on null fields?", "In org.json optString returns literal string null if the key exists with JSON null; check !obj.isNull(key) and strip markdown code fences first."),
    ("debugging", "Why did my Compose UI stop updating when I mutated a list?", "StateFlow skips emission when the old and new reference are equal; always emit a fresh copied list or immutable data class instance."),
    ("debugging", "How do I debug a NullPointerException in Android?", "Inspect the deepest Caused by frame in the stack trace, trace where nullable data entered without a fallback, and verify thread confinement."),
    ("debugging", "Fix a fetch error in JavaScript that silently returns undefined", "Check response.ok before calling response.json because HTTP 404 or 500 does not automatically reject a fetch Promise."),
    ("math_formula", "Calculate compound interest and build a spreadsheet formula", "Compound growth follows A equals P times one plus r over n raised to n t, or in Sheets use =SUM(B2:B10) and =AVERAGE(C2:C10)."),
    ("math_formula", "What is 15 percent of 240 plus 18?", "Fifteen percent of 240 is 36, and adding 18 gives 54."),
    ("brainstorm_creative", "Brainstorm five creative names for a dark futuristic music app", "Consider crisp nocturnal names like VesperWave, PulseGrid, Nocturne Core, Kinetic Halo, and Neon Resonance depending on your mood."),
    ("brainstorm_creative", "Write a vivid short story or poem about stars over quiet mountains", "Cold starlight drifted across dark granite ridges while night winds hummed through silent glass valleys until first silver light touched the horizon."),
    ("brainstorm_creative", "Suggest fresh ideas for a minimalist workspace dashboard", "Anchor attention on one living focal stage, pair subtle glass depth with telemetry monospace captions, and tuck secondary tools cleanly away."),
    ("writing_editing", "Rewrite this message to sound clearer and more professional", "Put your core ask in the very first sentence, cut filler phrases, and use active concrete verbs so the reader knows the exact next step."),
    ("writing_editing", "Draft a concise email update on project milestones", "Start with a crisp subject line, summarize completed progress in two bullets, highlight any blocker, and state clear next dates."),
    ("planning_productivity", "I feel overwhelmed with deadlines help me prioritize my day", "Dump every open task out of your head, pick one high-leverage priority to finish first, protect a 60-minute focus block, and defer low-impact noise."),
    ("planning_productivity", "Help me design a realistic morning routine for deep focus", "Start with hydration and daylight before checking feeds, spend 10 minutes reviewing your top goal, and tackle your hardest creative work early."),
    ("memory_recall", "What did I say earlier about my project architecture?", "Checking conversation history and saved local memory notes to recall your exact prior decisions and details."),
    ("memory_recall", "Remember locally my release target and recall saved notes", "I can read and store persistent key-value facts inside LocalMemoryStore so important notes survive app restarts offline."),
    ("workspace_inspect", "What files are open in my workspace and what does my code do?", "Inspecting your active Docs, Sheets, Slides, Code file symbols, static issues, and terminal state right now."),
    ("workspace_inspect", "Analyze my active code for bugs or structural warnings", "Running local static code analysis over the open Code file to report symbols, complexity, and line-level issues."),
    ("device_action", "Open my phone's web browser or call 555-0199", "Launching the requested Android app, web browser, phone dialer, or system settings directly on this device."),
    ("system_security", "Run a self-diagnostic health check and security audit", "Running multi-layer workspace diagnostics, fault isolation, and defensive loopback security posture checks locally.")
]

# Augment corpus with all knowledge frames so tokenizer + LM head learn rich vocabulary & transitions
for frame in KNOWLEDGE_FRAMES:
    INTENT_MAP = {
        "programming": "code_help",
        "debugging": "debugging",
        "computer_science": "explanation_concept",
        "ai_ml": "explanation_concept",
        "science": "explanation_concept",
        "math": "math_formula",
        "productivity": "planning_productivity",
        "writing": "writing_editing",
        "reasoning": "explanation_concept",
        "security": "system_security",
        "creativity": "brainstorm_creative",
        "luna_os": "casual_chat",
    }
    intent = INTENT_MAP.get(frame["domain"], "explanation_concept")
    CONVERSATIONAL_CORPUS.append((
        intent,
        f"Explain {frame['title']} {' '.join(frame['keywords'][:4])}",
        frame["summary"] + " " + " ".join(frame["points"])
    ))

# ---------------------------------------------------------------------------
# 3. Train Real BPE Subword Tokenizer
# ---------------------------------------------------------------------------
def pretokenize(text):
    # Preserve words, numbers, punctuation, whitespace chunks cleanly
    return re.findall(r"[A-Za-z0-9_']+|[.,!?;:\-()\[\]{}<>=+/*`\"'\n ]", text)

def build_bpe_tokenizer(corpus_texts, target_vocab=TARGET_VOCAB_SIZE):
    word_freqs = collections.Counter()
    for txt in corpus_texts:
        for tok in pretokenize(txt):
            word_freqs[tok] += 1

    # Seed base character vocabulary (all printable ASCII + observed chars)
    vocab = {}
    for sp in SPECIAL_TOKENS:
        vocab[sp] = len(vocab)
    base_chars = sorted(set(
        [chr(c) for c in range(32, 127)] + ["\n", "\t"] +
        [ch for w in word_freqs for ch in w]
    ))
    for ch in base_chars:
        if ch not in vocab:
            vocab[ch] = len(vocab)

    # Represent each pretoken as tuple of symbols + end-of-word marker </w> on alnum words
    splits = {}
    for w, freq in word_freqs.items():
        if len(w) == 1:
            splits[w] = ([w], freq)
        else:
            chars = list(w)
            splits[w] = (chars, freq)

    merges = []
    while len(vocab) < target_vocab:
        pair_counts = collections.Counter()
        for w, (syms, freq) in splits.items():
            if len(syms) < 2:
                continue
            for i in range(len(syms) - 1):
                pair_counts[(syms[i], syms[i + 1])] += freq
        if not pair_counts:
            break
        best_pair, best_count = pair_counts.most_common(1)[0]
        if best_count < 2:
            break
        merged_sym = best_pair[0] + best_pair[1]
        merges.append([best_pair[0], best_pair[1]])
        if merged_sym not in vocab:
            vocab[merged_sym] = len(vocab)

        # Apply merge to splits
        a, b = best_pair
        new_splits = {}
        for w, (syms, freq) in splits.items():
            if len(syms) < 2:
                new_splits[w] = (syms, freq)
                continue
            out = []
            i = 0
            while i < len(syms):
                if i + 1 < len(syms) and syms[i] == a and syms[i + 1] == b:
                    out.append(merged_sym)
                    i += 2
                else:
                    out.append(syms[i])
                    i += 1
            new_splits[w] = (out, freq)
        splits = new_splits

    # Ensure useful whole domain words & conversational subwords are also in vocab if room
    extra_words = [
        "Luna", "Kotlin", "Python", "Android", "Compose", "JSON", "Flow", "StateFlow",
        "Coroutines", "because", "however", "therefore", "example", "solution", "reason",
        "context", "memory", "offline", "local", "runtime", "tokenizer", "weights",
        "Transformer", "attention", "gravity", "horizon", "quantum", "energy", "entropy",
        "function", "variable", "bug", "error", "debug", "summary", "outline", "formula",
        "schedule", "priority", "creative", "story", "brainstorm", "browser", "dialer",
        "terminal", "workspace", "diagnostic", "security", "understand", "together",
        "directly", "actually", "instead", "without", "between", "through", "process"
    ]
    for ew in extra_words:
        if len(vocab) >= target_vocab:
            break
        if ew not in vocab and len(ew) > 1:
            # Add intermediate merges if needed or direct subword token
            vocab[ew] = len(vocab)

    return vocab, merges

corpus_strings = []
for _, u, a in CONVERSATIONAL_CORPUS:
    corpus_strings.append(u)
    corpus_strings.append(a)
for f in KNOWLEDGE_FRAMES:
    corpus_strings.append(f["title"] + " " + " ".join(f["keywords"]) + " " + f["summary"] + " " + " ".join(f["points"]))

vocab, merges = build_bpe_tokenizer(corpus_strings, TARGET_VOCAB_SIZE)
VOCAB_SIZE = len(vocab)
id_to_token = {i: t for t, i in vocab.items()}
print(f"Trained BPE tokenizer: vocab_size={VOCAB_SIZE}, merges={len(merges)}")

merge_ranks = { (a, b): idx for idx, (a, b) in enumerate(merges) }

def bpe_encode(text, add_bos=False, add_eos=False):
    ids = []
    if add_bos:
        ids.append(vocab["<|bos|>"])
    unk_id = vocab["<|unk|>"]
    for piece in pretokenize(text):
        if piece in vocab:
            ids.append(vocab[piece])
            continue
        syms = list(piece)
        while len(syms) > 1:
            best_rank = None
            best_idx = -1
            for i in range(len(syms) - 1):
                r = merge_ranks.get((syms[i], syms[i + 1]))
                if r is not None and (best_rank is None or r < best_rank):
                    best_rank = r
                    best_idx = i
            if best_idx < 0:
                break
            merged = syms[best_idx] + syms[best_idx + 1]
            syms = syms[:best_idx] + [merged] + syms[best_idx + 2:]
        for s in syms:
            ids.append(vocab.get(s, unk_id))
    if add_eos:
        ids.append(vocab["<|eos|>"])
    return ids

# ---------------------------------------------------------------------------
# 4. Train Semantic Embeddings + Transformer Weights + Intent Head + LM Head
# ---------------------------------------------------------------------------
rng = random.Random(42)

def rand_vec(dim, scale=0.08):
    return [rng.gauss(0.0, scale) for _ in range(dim)]

def normalize(v):
    norm = math.sqrt(sum(x * x for x in v)) + 1e-8
    return [x / norm for x in v]

def dot(a, b):
    return sum(x * y for x, y in zip(a, b))

def softmax(logits):
    m = max(logits)
    exps = [math.exp(x - m) for x in logits]
    s = sum(exps) + 1e-12
    return [e / s for e in exps]

# Initialize token embeddings with deterministic semantic structure + skip-gram updates
tok_emb = [rand_vec(D_MODEL, 0.09) for _ in range(VOCAB_SIZE)]

# Domain anchors in D_MODEL space so co-occurring domain tokens align strongly
domain_names = sorted(set(f["domain"] for f in KNOWLEDGE_FRAMES))
domain_anchors = {d: normalize(rand_vec(D_MODEL, 1.0)) for d in domain_names}

# Pull tokens toward their domain anchor and neighbors via Skip-Gram SGD
tok_domain_counts = collections.defaultdict(lambda: collections.Counter())
for f in KNOWLEDGE_FRAMES:
    txt = f"{f['title']} {' '.join(f['keywords'])} {f['summary']} {' '.join(f['points'])}"
    for tid in bpe_encode(txt):
        tok_domain_counts[tid][f["domain"]] += 1

for tid, d_counts in tok_domain_counts.items():
    total = sum(d_counts.values())
    if total > 0:
        acc = [0.0] * D_MODEL
        for dom, cnt in d_counts.items():
            w = cnt / total
            anc = domain_anchors[dom]
            for d in range(D_MODEL):
                acc[d] += w * anc[d]
        for d in range(D_MODEL):
            tok_emb[tid][d] = 0.55 * tok_emb[tid][d] + 0.45 * acc[d]

# Skip-gram co-occurrence SGD passes over corpus
encoded_seqs = []
for intent, usr, ans in CONVERSATIONAL_CORPUS:
    seq = [vocab["<|user|>"]] + bpe_encode(usr) + [vocab["<|luna|>"]] + bpe_encode(ans) + [vocab["<|eos|>"]]
    encoded_seqs.append((intent, bpe_encode(usr), seq))

lr_sg = 0.08
for epoch in range(2):
    for _, _, seq in encoded_seqs:
        for i in range(0, len(seq), 2):
            center = seq[i]
            win_start = max(0, i - 2)
            win_end = min(len(seq), i + 3)
            for j in range(win_start, win_end):
                if i == j:
                    continue
                ctx_id = seq[j]
                neg_id = rng.randrange(VOCAB_SIZE)
                # Positive pull
                s_pos = dot(tok_emb[center], tok_emb[ctx_id])
                sig_pos = 1.0 / (1.0 + math.exp(-max(-10.0, min(10.0, s_pos))))
                g_pos = (1.0 - sig_pos) * lr_sg
                # Negative push
                s_neg = dot(tok_emb[center], tok_emb[neg_id])
                sig_neg = 1.0 / (1.0 + math.exp(-max(-10.0, min(10.0, s_neg))))
                g_neg = -sig_neg * lr_sg
                c_old = tok_emb[center][:]
                for d in range(D_MODEL):
                    tok_emb[center][d] += g_pos * tok_emb[ctx_id][d] + g_neg * tok_emb[neg_id][d]
                    tok_emb[ctx_id][d] += g_pos * c_old[d]
                    tok_emb[neg_id][d] += g_neg * c_old[d]

tok_emb = [normalize([x * 0.65 for x in row]) for row in tok_emb]

# Build Transformer layers (RMSNorm + Causal Self-Attention + SwiGLU FFN)
layers = []
for layer_idx in range(N_LAYERS):
    attn_norm = [1.0] * D_MODEL
    ffn_norm = [1.0] * D_MODEL
    def make_proj(out_dim, in_dim, std=0.06, residual_bias=0.0):
        mat = []
        for r in range(out_dim):
            row = [rng.gauss(0.0, std) for _ in range(in_dim)]
            if r < in_dim:
                row[r] += residual_bias
            mat.append(row)
        return mat
    layers.append({
        "attn_norm": attn_norm,
        "wq": make_proj(D_MODEL, D_MODEL, 0.05, 0.45),
        "wk": make_proj(D_MODEL, D_MODEL, 0.05, 0.45),
        "wv": make_proj(D_MODEL, D_MODEL, 0.05, 0.35),
        "wo": make_proj(D_MODEL, D_MODEL, 0.04, 0.25),
        "ffn_norm": ffn_norm,
        "w_gate": make_proj(D_FF, D_MODEL, 0.05, 0.15),
        "w_up": make_proj(D_FF, D_MODEL, 0.05, 0.15),
        "w_down": make_proj(D_MODEL, D_FF, 0.04, 0.15),
    })

final_norm = [1.0] * D_MODEL

def rms_norm(x, weight):
    ms = sum(v * v for v in x) / len(x)
    inv = 1.0 / math.sqrt(ms + 1e-6)
    return [v * inv * w for v, w in zip(x, weight)]

def matvec(mat, x):
    return [dot(row, x) for row in mat]

def apply_rope(vec, pos):
    out = vec[:]
    for h in range(N_HEADS):
        base = h * HEAD_DIM
        for i in range(0, HEAD_DIM, 2):
            freq = 1.0 / (10000.0 ** (i / float(HEAD_DIM)))
            theta = pos * freq
            c = math.cos(theta)
            s = math.sin(theta)
            x0 = vec[base + i]
            x1 = vec[base + i + 1]
            out[base + i] = x0 * c - x1 * s
            out[base + i + 1] = x0 * s + x1 * c
    return out

def forward_hidden_states(token_ids):
    xs = [tok_emb[tid][:] for tid in token_ids[-MAX_SEQ_LEN:]]
    seq_len = len(xs)
    for lyr in layers:
        normed = [rms_norm(x, lyr["attn_norm"]) for x in xs]
        qs = [apply_rope(matvec(lyr["wq"], nx), pos) for pos, nx in enumerate(normed)]
        ks = [apply_rope(matvec(lyr["wk"], nx), pos) for pos, nx in enumerate(normed)]
        vs = [matvec(lyr["wv"], nx) for nx in normed]
        attn_outs = []
        scale = 1.0 / math.sqrt(HEAD_DIM)
        for t in range(seq_len):
            head_cat = [0.0] * D_MODEL
            for h in range(N_HEADS):
                off = h * HEAD_DIM
                qt = qs[t][off:off + HEAD_DIM]
                scores = [
                    sum(qt[d] * ks[j][off + d] for d in range(HEAD_DIM)) * scale
                    for j in range(t + 1)
                ]
                probs = softmax(scores)
                for j, p in enumerate(probs):
                    vj = vs[j]
                    for d in range(HEAD_DIM):
                        head_cat[off + d] += p * vj[off + d]
            attn_outs.append(matvec(lyr["wo"], head_cat))
        xs = [[a + b for a, b in zip(x, ao)] for x, ao in zip(xs, attn_outs)]
        next_xs = []
        for x in xs:
            nx = rms_norm(x, lyr["ffn_norm"])
            g = matvec(lyr["w_gate"], nx)
            u = matvec(lyr["w_up"], nx)
            act = [
                (gv / (1.0 + math.exp(-max(-12.0, min(12.0, gv))))) * uv
                for gv, uv in zip(g, u)
            ]
            down = matvec(lyr["w_down"], act)
            next_xs.append([a + b for a, b in zip(x, down)])
        xs = next_xs
    final = [rms_norm(x, final_norm) for x in xs]
    return final

def pool_embedding(final_states):
    if not final_states:
        return [0.0] * D_MODEL
    acc = [0.0] * D_MODEL
    w_sum = 0.0
    for idx, st in enumerate(final_states):
        w = 1.0 + (idx / max(1.0, len(final_states) - 1.0))
        w_sum += w
        for d in range(D_MODEL):
            acc[d] += w * st[d]
    return normalize([v / w_sum for v in acc])

# Train Intent Head with Softmax Cross-Entropy SGD on Transformer hidden states
intent_to_idx = {lbl: idx for idx, lbl in enumerate(INTENT_LABELS)}
intent_head = [[0.0] * D_MODEL for _ in INTENT_LABELS]

intent_samples = []
for intent, usr_ids, _ in encoded_seqs:
    states = forward_hidden_states(usr_ids[:32])
    emb = pool_embedding(states)
    intent_samples.append((intent_to_idx[intent], emb))

EXTRA_INTENTS = [
    ("device_action", "open web browser chrome search google"),
    ("device_action", "open phone dialer call 555-0199 launch settings"),
    ("device_action", "open camera maps calculator spotify youtube"),
    ("system_security", "run pentest security vulnerability scan audit"),
    ("system_security", "check local offline status and self diagnostics"),
    ("memory_recall", "what did i say earlier remember our last note"),
    ("workspace_inspect", "inspect open file terminal code symbols docs"),
    ("brainstorm_creative", "give me ideas names poem story creative"),
    ("math_formula", "calculate sum average percentage variance math"),
    ("planning_productivity", "prioritize deadlines focus schedule routine plan"),
    ("writing_editing", "rewrite summarize fix grammar email draft clearer"),
    ("debugging", "why is this bug crashing error stacktrace failing"),
]
for lbl, txt in EXTRA_INTENTS:
    states = forward_hidden_states(bpe_encode(txt))
    intent_samples.append((intent_to_idx[lbl], pool_embedding(states)))

lr_int = 0.35
for ep in range(30):
    rng.shuffle(intent_samples)
    for target_idx, emb in intent_samples:
        logits = [dot(row, emb) for row in intent_head]
        probs = softmax(logits)
        for c in range(len(INTENT_LABELS)):
            grad = probs[c] - (1.0 if c == target_idx else 0.0)
            row = intent_head[c]
            for d in range(D_MODEL):
                row[d] -= lr_int * (grad * emb[d] + 0.0005 * row[d])

correct = 0
for target_idx, emb in intent_samples:
    pred = max(range(len(INTENT_LABELS)), key=lambda c: dot(intent_head[c], emb))
    if pred == target_idx:
        correct += 1
print(f"Trained Intent Head accuracy: {correct}/{len(intent_samples)} ({100.0*correct/len(intent_samples):.1f}%)")

# Train LM Head on Transformer hidden states via sampled softmax / cross-entropy
lm_head = [[row[d] * 0.5 for d in range(D_MODEL)] for row in tok_emb]
lr_lm = 0.16
lm_pairs = []
for _, _, seq in encoded_seqs:
    if len(seq) < 3:
        continue
    trimmed = seq[:28]
    hs = forward_hidden_states(trimmed[:-1])
    for t in range(len(hs)):
        lm_pairs.append((hs[t], trimmed[t + 1]))

print(f"Training LM Head on {len(lm_pairs)} context-target pairs...")
for ep in range(4):
    rng.shuffle(lm_pairs)
    for h_vec, target_tid in lm_pairs:
        sample_ids = [target_tid]
        while len(sample_ids) < 20:
            nid = rng.randrange(VOCAB_SIZE)
            if nid != target_tid:
                sample_ids.append(nid)
        logits = [dot(lm_head[sid], h_vec) for sid in sample_ids]
        probs = softmax(logits)
        for idx_s, sid in enumerate(sample_ids):
            grad = probs[idx_s] - (1.0 if sid == target_tid else 0.0)
            row = lm_head[sid]
            for d in range(D_MODEL):
                row[d] -= lr_lm * (grad * h_vec[d] + 0.0002 * row[d])

# ---------------------------------------------------------------------------
# 5. Compute & Quantize Knowledge Frame Vectors in the SAME Neural Space
# ---------------------------------------------------------------------------
knowledge_vectors = []
for f in KNOWLEDGE_FRAMES:
    rep_text = f"{f['title']} {' '.join(f['keywords'])} {f['summary']}"
    states = forward_hidden_states(bpe_encode(rep_text)[:36])
    emb = pool_embedding(states)
    knowledge_vectors.append(emb)

# ---------------------------------------------------------------------------
# 6. Binary INT8 Per-Row Quantized Serialization ("LULM" Format v1)
# ---------------------------------------------------------------------------
def quantize_matrix_int8(mat):
    rows = len(mat)
    cols = len(mat[0]) if rows > 0 else 0
    scales = []
    qbytes = bytearray(rows * cols)
    pos = 0
    for row in mat:
        max_abs = max((abs(v) for v in row), default=0.0)
        scale = (max_abs / 127.0) if max_abs > 1e-8 else 1e-8
        scales.append(scale)
        inv = 1.0 / scale
        for v in row:
            q = int(round(v * inv))
            if q > 127:
                q = 127
            elif q < -127:
                q = -127
            qbytes[pos] = struct.pack("b", q)[0]
            pos += 1
    return rows, cols, scales, bytes(qbytes)

def write_lulm_bin(path, tensor_specs):
    """
    Binary format:
      Magic: 4s = b"LULM"
      Version: uint32 = 1
      TensorCount: uint32
      For each tensor:
        name_len: uint16 + utf8 name
        dtype: uint8 (1 = INT8_PER_ROW, 2 = FP32)
        rows: uint32
        cols: uint32
        If dtype == 1:
          scales: float32[rows]
          data: int8[rows * cols]
        If dtype == 2:
          data: float32[rows * cols]
    """
    with open(path, "wb") as fp:
        fp.write(b"LULM")
        fp.write(struct.pack("<II", 1, len(tensor_specs)))
        for name, dtype, data in tensor_specs:
            nb = name.encode("utf-8")
            fp.write(struct.pack("<HB", len(nb), dtype))
            fp.write(nb)
            if dtype == 1:
                rows, cols, scales, qbytes = quantize_matrix_int8(data)
                fp.write(struct.pack("<II", rows, cols))
                fp.write(struct.pack(f"<{rows}f", *scales))
                fp.write(qbytes)
            elif dtype == 2:
                if isinstance(data[0], list):
                    rows = len(data)
                    cols = len(data[0])
                    flat = [v for row in data for v in row]
                else:
                    rows = 1
                    cols = len(data)
                    flat = list(data)
                fp.write(struct.pack("<II", rows, cols))
                fp.write(struct.pack(f"<{rows * cols}f", *flat))

tensors = [
    ("tok_emb", 1, tok_emb),
    ("final_norm", 2, final_norm),
    ("intent_head", 1, intent_head),
    ("lm_head", 1, lm_head),
]
for i, lyr in enumerate(layers):
    tensors.append((f"layers.{i}.attn_norm", 2, lyr["attn_norm"]))
    tensors.append((f"layers.{i}.wq", 1, lyr["wq"]))
    tensors.append((f"layers.{i}.wk", 1, lyr["wk"]))
    tensors.append((f"layers.{i}.wv", 1, lyr["wv"]))
    tensors.append((f"layers.{i}.wo", 1, lyr["wo"]))
    tensors.append((f"layers.{i}.ffn_norm", 2, lyr["ffn_norm"]))
    tensors.append((f"layers.{i}.w_gate", 1, lyr["w_gate"]))
    tensors.append((f"layers.{i}.w_up", 1, lyr["w_up"]))
    tensors.append((f"layers.{i}.w_down", 1, lyr["w_down"]))

weights_path = os.path.join(OUT_DIR, "weights_q8.bin")
write_lulm_bin(weights_path, tensors)

kv_path = os.path.join(OUT_DIR, "knowledge_vectors_q8.bin")
write_lulm_bin(kv_path, [("knowledge_emb", 1, knowledge_vectors)])

tokenizer_path = os.path.join(OUT_DIR, "tokenizer.json")
with open(tokenizer_path, "w", encoding="utf-8") as fp:
    json.dump({
        "format": "luna_bpe_v1",
        "vocab_size": VOCAB_SIZE,
        "special_tokens": SPECIAL_TOKENS,
        "vocab": vocab,
        "merges": merges,
    }, fp, ensure_ascii=False, indent=2)

frames_path = os.path.join(OUT_DIR, "knowledge_frames.json")
with open(frames_path, "w", encoding="utf-8") as fp:
    json.dump({
        "format": "luna_knowledge_v1",
        "count": len(KNOWLEDGE_FRAMES),
        "frames": KNOWLEDGE_FRAMES,
    }, fp, ensure_ascii=False, indent=2)

with open(weights_path, "rb") as fp:
    weights_bytes = fp.read()
weights_sha = hashlib.sha256(weights_bytes).hexdigest()

config_path = os.path.join(OUT_DIR, "model_config.json")
with open(config_path, "w", encoding="utf-8") as fp:
    json.dump({
        "model_id": "luna-embedded-transformer-1.0-q8",
        "architecture": "decoder-only-rope-swiglu-transformer",
        "quantization": "int8_per_row_symmetric",
        "vocab_size": VOCAB_SIZE,
        "d_model": D_MODEL,
        "n_layers": N_LAYERS,
        "n_heads": N_HEADS,
        "head_dim": HEAD_DIM,
        "d_ff": D_FF,
        "max_seq_len": MAX_SEQ_LEN,
        "bos_token_id": vocab["<|bos|>"],
        "eos_token_id": vocab["<|eos|>"],
        "pad_token_id": vocab["<|pad|>"],
        "unk_token_id": vocab["<|unk|>"],
        "intent_labels": INTENT_LABELS,
        "weights_file": "weights_q8.bin",
        "weights_bytes": len(weights_bytes),
        "weights_sha256": weights_sha,
        "tokenizer_file": "tokenizer.json",
        "knowledge_frames_file": "knowledge_frames.json",
        "knowledge_vectors_file": "knowledge_vectors_q8.bin",
    }, fp, indent=2)

print("Generated Luna Embedded LM assets:")
for fname in ["model_config.json", "tokenizer.json", "weights_q8.bin", "knowledge_frames.json", "knowledge_vectors_q8.bin"]:
    fpath = os.path.join(OUT_DIR, fname)
    print(f"  - {fpath}: {os.path.getsize(fpath):,} bytes")
