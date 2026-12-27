# The engine

    spec 1.0.0

The engine reads one `kvtrace` file (`kvtrace 1` or `kvtrace 2`, `trace-format.md`) and a few run
settings and writes two text files. This chapter has five parts:

1. **Mathematical layer** — numbered definitions `DEF-1…DEF-13` in naturals, integers and lists.
   This is the text that is transcribed into AnTT (`specs/*.antt`) with little change, and the
   same text is what the Kotlin implementation and its tests follow. §1 also carries the lemmas
   `L-1…L-8` the transcription needs.
2. **Interface layer** — `REQ-E-1…REQ-E-28`: CLI, exit and error codes, exact output bytes,
   number formatting, ties and boundary cases, input bounds, input limits.
3. **Reference algorithm** — pseudocode and the argument that it computes the definitions (§1).
4. **Properties** — `PROP-1…PROP-21`: the properties that the Rattle proof must establish (all
   except PROP-20, the `reach` model, outside the proof) and the Kotlin tests must check, each
   linked to its DEF and REQ.
5. **Trusted base** — `TB-1…TB-10`, and what is not claimed.

Throughout, `W = area.width`, `L = area.height` (metres, integers), `T = duration` (steps of 1 s),
`K = history`, `r = radius` (metres, integer), `N = devices`, `maxCells = the --max-cells
setting` (default 10^8, REQ-E-24). A trace gives the positions `q(t, k) = (x_cm, y_cm) ∈ ℕ × ℕ`
for `t = 1…T`, `k = 0…N−1` (REQ-T-7) and, in `kvtrace 2`, a reach `R(t, k) = reach_cm`
(REQ-T-20).

---

## 1. Mathematical layer

Everything in this section is in ℕ (natural numbers, subtraction truncating at 0), ℤ where
explicitly said, and `List` (finite lists with `length`, `++`, `filter`, `map`). There are no
reals and no floating-point numbers anywhere in the definitions. Notation: `a div b` is integer
division on ℕ (`n div 0 = 0`, as in AnTT's `◌/◌`), `a mod b` the remainder.

### DEF-1 — Grid and cell enumeration

For `W, L : ℕ` with `W ≥ 1`, `L ≥ 1`, a cell is a pair `c = (i, j) : ℕ × ℕ`.

```
inG(W, L, (i, j))  =  (i < W) × (j < L)

row(W, l)      : List (ℕ × ℕ)      row(0, l) = [],                            row(suc w, l) = row(w, l) ++ [(w, l)]
cells(W, 0)    = []                cells(W, suc l) = cells(W, l) ++ row(W, l)
G(W, L)        = { c : ℕ × ℕ | inG(W, L, c) }              -- as a predicate
```

`cells(W, L)` lists the cells of `G` with `j` the outer index, so `(i, j)` sits at position
`j·W + i`; `length (cells(W, L)) = W·L` (by induction on `L`, with `length (row(W, l)) = W`).
The **cell index** used by the algorithm is `index(i, j) = i·L + j` — row-major, `i` the outer
index with `j` fastest, a different order from the enumeration — and
`cells(W, L)[j·W + i] = (i, j)` for `inG(W, L, (i, j))` (`L-5`).

### DEF-2 — Position and anchor

For a stored position `q = (x_cm, y_cm) : ℕ × ℕ`:

```
anchor(x_cm, y_cm)  =  (x_cm div 100, y_cm div 100)
```

The anchor is defined for every `q : ℕ × ℕ`. The bound `x_cm ≤ 100·W`, `y_cm ≤ 100·L` is a
validation rule (REQ-T-7, E11), not part of the definition; with it the anchor is at most
`(W, L)` and the disk is clipped (DEF-3, REQ-E-15 T5, T14).

### DEF-3 — Lattice disk

```
diff(a, b)        =  if b ≤ a then a − b else b − a                 -- ℕ-valued absolute difference
d2(c, a)          =  diff(c.0, a.0) · diff(c.0, a.0) + diff(c.1, a.1) · diff(c.1, a.1)
inDisk(r, a, c)   =  d2(c, a) ≤ r · r                               for r : ℕ
D(W, L, r, a)     =  { c : ℕ × ℕ | inG(W, L, c) × inDisk(r, a, c) }
```

`diff` keeps every quantity in ℕ: neither `(i − a_x)²` nor the subtraction is ever evaluated on
ℤ. In ℤ the same predicate is `(i − a_x)² + (j − a_y)² ≤ r²`. Both forms MUST be computed in an
integer type wide enough that `r·r` and `d2` cannot overflow (`L-7`, REQ-E-16). `r = 0` gives
`D = {a}` if `a ∈ G`, else `∅`.

### DEF-4 — Covered set at a time

For a trace `τ : {1…T} × {0…N−1} → ℕ × ℕ` and `t ∈ 1…T`:

```
S(t, c)  =  inG(W, L, c) × (∃ k : ℕ. k < N × inDisk(r, anchor(τ(t, k)), c))
S(t)     =  { c | S(t, c) }
```

The set is a union over the devices: two devices at the same anchor contribute one cell.

### DEF-5 — Instantaneous count

```
I(t)  =  length (filter (λ c. S(t, c)) (cells(W, L)))  =  |S(t)|
```

### DEF-6 — History sets, two regimes

```
lo(t)          =  if t + 1 ≤ K then 1 else t + 1 − K                   -- max(1, t − K + 1), in ℕ
U(0, c)        =  ⊥                                                    -- the empty set
U(t, c)        =  U(t − 1, c) ∨ S(t, c)                                -- union over s = 1…t
Wset(t, c)     =  ∃ s : ℕ. lo(t) ≤ s × s ≤ t × S(s, c)                 -- for K ≥ 1: union over s = lo(t)…t
```

`U(t)` is the cumulative union; `Wset(t)` is the `K`-step window. For `t < K` the window is
partial: `lo(t) = 1`. For `K ≤ 0` the union regime is used and `Wset` is not defined. `Wset(t)`
equals `U(t)` when `K = T` and `t = T` (`L-6`, PROP-7).

### DEF-7 — Last-visit function and its form of the counts

```
last(0, c)  =  0
last(t, c)  =  if S(t, c) then t else last(t − 1, c)

u(t)        =  length (filter (λ c. last(t, c) ≥ 1)          (cells(W, L)))     -- = |U(t)|      (L-2)
w(t)        =  length (filter (λ c. last(t, c) ≥ lo(t))      (cells(W, L)))     -- = |Wset(t)|   (L-2)
bucket_t(v) =  length (filter (λ c. last(t, c) = v)          (cells(W, L)))     -- v = 0…t
```

`last(t, c)` is 0 when `c` has never been covered up to `t`, otherwise the last time at which it
was. `u` and `w` are the two history counts of DEF-8; `bucket_t` is the histogram of `last`.

### DEF-8 — Counts, summary integers, exact rational

```
h(t) =  if K ≥ 1 then w(t) else u(t)                                           -- the history_cells column

K ≤ 0:    mode = union        C = 1          Nsum = u(T)
K ≥ 1:    mode = window_mean  C = T − K + 1  Nsum = Σ_{t = K}^{T} w(t)

D = C · W · L                P = 100 · Nsum                R = P / D  (exact rational)
percent_num = P              percent_den = D               final_union_cells = u(T)
```

where `Σ_{t=K}^{T} w(t)` is the ℕ sum, defined recursively as `sigma(K) = w(K)` and
`sigma(t + 1) = sigma(t) + w(t + 1)` for `t = K…T−1`; `T ≥ K` is guaranteed by REQ-E-5. The pair
`(P, D)` is **not reduced** (the golden example with `K = −1` gives `800/100`, REQ-E-12). The
value `R = P/D` is a percentage (`0 ≤ R ≤ 100` by PROP-12). The formatted decimal is produced
outside the engine (§5, TB-6).

### DEF-9 — The abstract output

```
abs(W, L, r, K, T, N, τ)  =  record {
    series : List (ℕ × ℕ × ℕ)        = [ (t, I(t), h(t)) | t = 1…T ]
    mode   : {union, window_mean}
    window_sum = Nsum       window_count = C        duration = T
    total_cells = W·L       final_union_cells = u(T)
    percent_num = P         percent_den = D
    area = (W, L)           radius_m = r            history = K
}
```

This record is the mathematical value the engine computes; it carries no bytes yet. The
`trace_sha256` field of the output files is the SHA-256 of the trace bytes and is not part of
`abs` (it is added by the encoder, DEF-11).

### DEF-10 — The range-model interface inside the engine

A **range model** on the lattice is a pair of total functions on ℕ:

```
box    : ℕ × ℕ → ℕ × ℕ × ℕ × ℕ        box(x_cm, y_cm) = (i0, i1, j0, j1),  i0 ≤ i1, j0 ≤ j1
covers : ℕ × ℕ × ℕ × ℕ → Bool         covers(x_cm, y_cm, i, j)
```

with the contract: `covers(q, i, j)` is called only for cells of the closed box, i.e. only for
`i0 ≤ i ≤ i1` and `j0 ≤ j ≤ j1`; the engine clips the box to `G` (`i0 ← max(0, i0)`,
`i1 ← min(W−1, i1)`, and likewise for `j`); and the cell `(i, j) ∈ G` is covered by a device at
`q` iff it lies in the clipped box and `covers(q, i, j)` holds. The predicate `covers` MUST be
integer-only and deterministic. The disk model is DEF-3 with
`box(x_cm, y_cm) = (ax − r, ax + r, ay − r, ay + r)`, `covers = inDisk(r, (ax, ay), ·)`.

Two range models are specified for the engine (REQ-R-8): `disk` (DEF-3,
`kvtrace 1`) and `reach` (DEF-13, `kvtrace 2`). **`disk` is the model the proof covers**; `reach`
is implemented and tested in the Kotlin engine only and is outside the proof (PROP-20) — the Rattle build parses `kvtrace 2` and validates its column, and refuses the model.
The five link-probability models are in
`range-models.md`; the sampling of a reach is outside the engine; the reach is
drawn by the reach layer and carried in the trace as integer centimetres.

### DEF-11 — The encoder (bytes of the abstract output)

`dec : ℕ → List Byte` is the canonical decimal encoding: `dec(0) = "0"`, and for `n > 0` the
digits of `n` in base 10 with no leading zero. `emit(record)` is the pair of byte strings defined
by REQ-E-9, REQ-E-10, REQ-E-11, REQ-E-12, REQ-E-13 (series and summary). `emit` is injective on
records differing in `series`, `mode`, `window_sum`, `window_count`, `final_union_cells`,
`percent_num`, `percent_den`, or in the header values.

### DEF-12 — Well-formedness

```
WF₁(W, L, r, K, T, N, bytes)   -- a kvtrace 1 input, the `disk` model
       bytes is a canonical kvtrace 1 text with devices = N, duration = T, area = WxL,
       dt = 1, all metadata grammars of trace-format.md §2, satisfying REQ-T-1…REQ-T-8
   ×   0 ≤ r ≤ 10^6                                      (r an integer, REQ-E-4)
   ×   (K ≤ 0 ∨ 1 ≤ K ≤ T)                               (REQ-E-5)
   ×   101·T·W·L ≤ 2^63 − 1                              (the envelope V, REQ-E-16)
   ×   W·L ≤ maxCells                                    (REQ-E-24)

WF₂(W, L, K, T, N, bytes)      -- a kvtrace 2 input, the `reach` model
       bytes is a canonical kvtrace 2 text with devices = N, duration = T, area = WxL,
       dt = 1, reach_model of REQ-T-21, reach_cm ≤ 10^8 in every row,
       satisfying REQ-T-1…REQ-T-8 and REQ-T-19…REQ-T-22
   ×   (K ≤ 0 ∨ 1 ≤ K ≤ T)                               (REQ-E-5)
   ×   101·T·W·L ≤ 2^63 − 1                              (the envelope V, REQ-E-16)
   ×   W·L ≤ maxCells                                    (REQ-E-24)

WF  =  WF₁ ∪ WF₂
```

The abstract specification is **total on WF**: for every input in WF, `abs` of DEF-9 is defined
(with DEF-4 read as DEF-13 for a `kvtrace 2` input). On an input outside WF the engine MUST NOT
produce output; it MUST report the error code of REQ-E-7 or REQ-T-15 (PROP-9, PROP-21). `WF` is
the precondition of every property in §4.

### DEF-13 — The sampled reach as an integer predicate (`kvtrace 2`, the `reach` model)

```
Q(R)                    =  (R·R) div 10^4                       R : ℕ, centimetres
inReach(R, a, c)        =  d2(c, a) ≤ Q(R)
box_R(x_cm, y_cm)       =  (ax − (R div 100), ax + (R div 100), ay − (R div 100), ay + (R div 100))
                           with (ax, ay) = anchor(x_cm, y_cm)
covers_R(x_cm, y_cm, i, j)  =  d2((i, j), anchor(x_cm, y_cm)) ≤ Q(R)
```

A `kvtrace 2` row `(t, k)` has position `q = τ(t, k)` and reach `R = reach_cm(t, k)`; it covers
the cells `c ∈ G` with `d2(c, anchor(q)) ≤ Q(R)`, i.e. the cells at lattice distance at most
`R/100` metres. `box_R` is the closed box of DEF-10 for this model; the loop of half-width
`R div 100` contains every cell that can satisfy the predicate (because `d2 ≤ Q(R)` implies
`|i − ax| ≤ R div 100` and `|j − ay| ≤ R div 100`). The product `R·R ≤ 10^16 < 2^54` and
`Q(R) ≤ 10^12` fit 64-bit integers; `d2 < 2^51` (L-7). A `disk` run is the case `R = 100·r` for
every row (L-9). The engine reads `R` from the trace and draws nothing: the sampling is in the
reach layer (`range-models.md` §5), outside the engine.

### Lemmas

**L-1 (quantisation anchor).** For a double `x ∈ [0, 21 474 836]`, with `k = ⌊x⌋`,
`f = x − k ∈ [0, 1)`, `q = toCm(x) = 100k + m`, `m = min(99, ⌊100f⌋)`: `m ∈ [0, 99]`,
`anchor(q) = q div 100 = k`, and `0 ≤ 100x − q < 1` (cm); `toCm` is monotone. *Proof.* `m ≤ 99`
gives `100k ≤ q ≤ 100k + 99`, so `q div 100 = k`. `m ≤ ⌊100f⌋ ≤ 100f` before the clamp and
`m = 99 < 100f` after it, so `100x − q = 100f − m ≥ 0`; and `m > 100f − 1` (rounding of `100f`
only raises it, the clamp only raises `m`), so `100f − m < 1`. Monotonicity: `k` and `m` are
non-decreasing in `x`. ∎ (This is the lemma that makes a trace's anchor equal to
`position.x.toInt()` for `x ≥ 0`.)

**L-2 (last-visit form).** For every `t : ℕ` and `c ∈ G`:
`U(t, c) ⇔ last(t, c) ≥ 1`, and for `K ≥ 1`, `Wset(t, c) ⇔ last(t, c) ≥ lo(t)`. Hence
`u(t) = |U(t)|` and `w(t) = |Wset(t)|`. *Proof.* Induction on `t`. `t = 0`: both sides are false
(`last(0,c)=0`, `lo(0)=1`). Step: `S(t,c)` ⇒ `last(t,c) = t ≥ 1` and `t ≥ lo(t)` (since
`lo(t) ≤ t` for `K ≥ 1`), both sides true. `¬S(t,c)` ⇒ `last(t,c) = last(t−1,c)`;
`U(t,c) ⇔ U(t−1,c) ⇔ last(t−1,c) ≥ 1`; and `Wset(t,c) ⇔ ∃s ∈ [lo(t), t−1]. S(s,c)`, which by
induction on `t` (the range `[lo(t), t−1]` is `[lo(t−1), t−1]` when `lo(t) = lo(t−1)`, and is
empty when `lo(t) = t`) equals `last(t−1,c) ≥ lo(t)`. ∎

**L-3 (threshold shift).** For `K ≥ 1`: `lo(t) ∈ {lo(t−1), lo(t−1) + 1}`; the increase
happens iff `t − K ≥ 1`, and then `lo(t) − 1 = t − K`; `lo(t) ≤ t`. *Proof.* Compute
`lo(t) = max(1, t − K + 1)` at `t` and `t − 1`. ∎ Hence a cell leaves the window at time `t` iff
its last visit was exactly `t − K` (`∪` of `L-2`).

**L-4 (bucket invariant).** `bucket_t(v) = #{c ∈ G : last(t, c) = v}` for `v = 0…t`;
`bucket_t(0) + … + bucket_t(t) = W·L`; `bucket_t(t) = I(t)` when every cell of `S(t)` is marked at
time `t` exactly once. *Proof.* `bucket_t` is defined as that count (DEF-7); the partition is
`G`, and `last(t, c) = t ⇔ S(t, c)` by DEF-7. ∎

**L-5 (cell index and bounds).** For `inG(W,L,(i,j))`: `index(i,j) = i·L + j < W·L`, and
`index` is injective on `G`; `index(i,j) = i·L + j` is the row-major index, `i` the outer index
with `j` fastest. The enumeration `cells` of DEF-1 has `j` the outer index, so
`cells(W, L)[j·W + i] = (i, j)` for `inG(W, L, (i, j))`; the enumeration position `j·W + i` and
the cell index `i·L + j` are different orders (e.g. `W = 3, L = 2`: `cells = [(0,0),(1,0),(2,0),
(0,1),(1,1),(2,1)]`, `index(1,1) = 3` but `cells[3] = (0,1)`, and `(1,1)` is at `1·3 + 1 = 4`).
*Proof.* `i ≤ W−1` ⇒ `i·L ≤ (W−1)L` ⇒ `i·L + j ≤ (W−1)L + (L−1) = W·L − 1`; if
`i·L + j = i'·L + j'` with `0 ≤ j, j' < L` then `(i − i')L = j' − j` with `|j' − j| < L`, so
`i = i'` and `j = j'`. Enumeration position: induction on `j`; `cells(W, 0) = []`, and
`cells(W, j+1) = cells(W, j) ++ row(W, j)` where `row(W, j) = [(0,j), …, (W−1,j)]` has length `W`,
so `(i, j)` is at position `j·W + i`, which is `< W·L` since `j < L` and `i < W`. ∎

**L-6 (disk count).** For `r : ℕ`, `N(r) = |D_r(0)| = #{ (u,v) ∈ ℤ² : u² + v² ≤ r² }`
(i.e. the unclipped disk) is

```
N(r) = 4r + 1 + 4 · Σ_{k=1}^{r} isqrt(r² − k²),     isqrt(n) = max{ k : k² ≤ n }
```

with `|N(r) − π r²| ≤ π√2·r + π/2` and `|N(r) − πr²|/(πr²) ≤ √2/r + 1/(2r²)`. Values:
`N(0..3, 5, 10, 20, 50, 100, 150, 200)` = 1, 5, 13, 29, 81, 317, 1257, 7845, 31417, 70681,
125629. *Proof idea.* Partition by the first coordinate `u = 0` (2r+1 values of `v`) and
`u = ±k` (2·isqrt(r²−k²)+1 each); the bound from the unit squares round the cells. ∎ The clipped
count `|D(W, L, r, a)|` is smaller and is checked by tests (TC-6…TC-9).

**L-7 (arithmetic envelope).** Under the validation envelope `V` of REQ-E-16:

| quantity | bound | fits |
|---|---|---|
| `x_cm, y_cm` | `≤ 100·W ≤ 2 147 483 600 < 2^31` | `i32`, `u64`, `ℕ` |
| anchor | `≤ 21 474 836 < 2^25` | `i32` |
| `diff(i, a_x)` | `< 2^25` | `i32` |
| `d2` | `< 2^51` | `i64`/`u64` (the squares MUST be computed in 64-bit arithmetic; a 32-bit `Int` square overflows) |
| cell index `i·L + j` | `< W·L < 2^49` | `i64`/`u64` |
| `I(t), h(t), bucket(v)` | `≤ W·L < 2^49` | `i64`/`u64` |
| `Nsum` | `≤ (T−K+1)·W·L ≤ T·W·L`; under `V` (101·T·W·L ≤ 2^63 − 1): `100·Nsum + D ≤ 101·T·W·L ≤ 2^63 − 1` | `i64` (Kotlin), `ℕ` (Rattle, unbounded) |
| `Q(R)`, `R·R` (reach model) | `Q(R) ≤ 10^12`, `R·R ≤ 10^16 < 2^54` for `R ≤ 10^8` (L-9) | `i64`/`u64` |

*Proof.* The tree of inequalities: `W·L ≤ 2^49 − 1` gives the index bound (L-5); `d2` is two
squares of numbers `< 2^25`; `bucket(v) ≤ W·L`; the clause `101·T·W·L ≤ 2^63 − 1` of `V` gives
`100·Nsum + D ≤ 100·T·W·L + T·W·L` (since `Nsum ≤ T·W·L` and `D = C·W·L ≤ T·W·L`, and for
`K ≤ 0`, `D = W·L`), which is `< 2^63`. The reference envelope `W·L ≤ 25·10^6`, `T ≤ 600` gives
`101·T·W·L = 1.515·10^12 < 2^63`. ∎

**L-8 (K = T).** For `K = T`: `w(T) = u(T)` and `C = 1`, `Nsum = w(T)`, `D = W·L`; so
`P/D = 100·u(T)/(W·L)` — the same rational as `K ≤ 0`, with a different `mode` label and
`window_sum`/`window_count` fields. *Proof.* `lo(T) = max(1, T−T+1) = 1`, so `Wset(T) = U(T)`
(DEF-6); `C = T − T + 1 = 1`. ∎

**L-9 (reach and disk agree; bounds).** For `r : ℕ`: `Q(100·r) = r²`, so
`inReach(100·r, a, c) ⇔ inDisk(r, a, c)` and `box_{100r}` is the box of DEF-10; a `kvtrace 1` run
with `--radius-m r` is therefore the `reach` model with `R = 100·r` in every row. For
`0 ≤ R ≤ 10^8`: `Q(R) ≤ 10^12`, `R div 100 ≤ 10^6`, `R·R ≤ 10^16 < 2^54`. *Proof.*
`(100r)² div 10^4 = (10^4·r²) div 10^4 = r²`; the other bounds are immediate (`2^54 =
18 014 398 509 481 984 > 10^16`). ∎

---

## 2. Interface layer

### 2.1 Command line

**REQ-E-1 (options).** The engine MUST accept exactly these options, each at most once, in any
order:

| Option | Required | Meaning |
|---|---|---|
| `--trace <path>` | yes | canonical text `kvtrace 1` or `kvtrace 2` file (uncompressed) |
| `--area WxL` | yes | the area; MUST equal the trace header's `area` (REQ-E-3) |
| `--range <name>` | no; default `disk` for a `kvtrace 1` trace, `reach` for a `kvtrace 2` trace | the range model: `disk` or `reach` (REQ-E-2, REQ-E-26, REQ-E-27) |
| `--radius-m <int>` | required for `disk`; MUST NOT be given for `reach` | disk radius `r`, an integer with `0 ≤ r ≤ 10^6` (REQ-E-4) |
| `--history <int>` | yes | `K`; `K ≤ 0` or `1 ≤ K ≤ T` (REQ-E-5) |
| `--max-cells <int>` | no; default `100000000` | maximum grid size in cells, `W·L ≤ max-cells`; an integer `1 ≤ m ≤ 2^49 − 1` (REQ-E-24) |
| `--out <prefix>` | yes | writes `<prefix>.series.csv` and `<prefix>.summary.csv` |

A missing required option, a duplicated option, an unknown option or a missing value MUST be
`E24` (exit 2). No other option exists. `--out -` is not a valid output in this version (it is a
path prefix). The `--max-cells` value is checked as `E26`, and the consistency of `--range` and
`--radius-m` with the trace version as `E27` (REQ-E-7).

**REQ-E-2 (range model).** `--range` names the range model: `disk` (the disk of DEF-3, a
`kvtrace 1` trace with `--radius-m`) or `reach` (the per-row reach of DEF-13, a `kvtrace 2`
trace). An unknown name MUST be exit code 4 with `E23` (not 2). The default is `disk` for a
`kvtrace 1` trace and `reach` for a `kvtrace 2` trace; any other pairing of the trace version,
`--range` and `--radius-m` is `E27` (REQ-E-27).

**REQ-E-3 (area agreement).** `--area` MUST equal the trace metadata's `area` (both sides
compared as the two integers `W` and `L`); a mismatch is `E20`.

**REQ-E-4 (radius).** `--radius-m` MUST be an integer with `0 ≤ r ≤ 10^6`; a non-integer, a
negative value or a value above `10^6` is `E21`.

**REQ-E-5 (history).** `K` MUST satisfy `K ≤ 0` or `1 ≤ K ≤ T`; otherwise `E22`.

**REQ-E-6 (exit codes).** The engine MUST exit 0 on success, 2 on any validation error (parse
errors `E01`–`E13`, settings errors `E20`–`E22`, `E24`–`E27`), 4 on `E23` (unknown range model).
No other exit code is defined for a validation outcome; a failure of the environment (file not
found, disk full, allocation failure) is outside the contract.

**REQ-E-7 (error lines and precedence).** Each error MUST be exactly one line on stderr:

```
kvtrace: E<nn> line <n>: <detail>        for E01…E13        (trace-format.md REQ-T-15)
core: E<nn>: <detail>                    for E20…E27
```

The first error found is the one reported. The checks of one run are made in one pass over the
trace (REQ-E-17), in this order (the order the CLI implements; TC-87):

1. **The options as arguments**, before the trace is opened: an unknown option, a duplicated
   option, a missing value or a missing required option (`--trace`, `--area`, `--history`,
   `--out`) is **E24**.
2. **The trace's format line, metadata block and column header**: the parse errors **E01**–**E06**
   (REQ-T-24), found before any setting is applied to the metadata.
3. **The settings the metadata now allows**, in this order: **E24** (a `--radius-m` missing for
   the `disk` model — checked before `E27`), then **E20**, **E21**, **E22**, **E23**, **E25**
   (envelope, REQ-E-25), **E26** (max cells, REQ-E-24), **E27** (trace version and range options,
   REQ-E-27). A malformed option value carries the code of its requirement and is found at its
   place in this step: `--area` → **E20**, `--radius-m` → **E21**, `--history` → **E22**,
   `--max-cells` → **E26**.
4. **The data rows, in file order**: the parse errors **E07**–**E13** (REQ-T-24); each row the
   parser accepts is handed to the engine in the same order. The engine has no error code of its
   own for a row: its `require` invariants (a `kvtrace 2` row has a reach, rows in time order)
   cannot fire on a trace the parser accepted.

Because step 3 reads only the metadata, a settings error the metadata shows is reported before a
data-row parse error of the same trace: `--area 11x10` on a trace whose line 12 is malformed is
E20, not E11. `<detail>` is free text and is not compared between implementations.

**Implementation envelope (informative; not a requirement of this spec).** The envelope `V` of
REQ-E-16 is the mathematical one and is unchanged; an implementation MAY accept less
(`conformance.md` §1). The Kotlin implementation of this spec keeps `last` as an `IntArray(W·L)`
(`IMPLEMENTING.md` §1) and refuses a grid with `W·L > 2^31 − 1`: the check is
`require(totalCells <= Int.MAX_VALUE)` in `CoverageCore.kt` (`Engine.init`), raised after step 3
and before the first data row of step 4. The Kotlin CLI reports it as **exit 2** with the one
line `core: the grid <W>x<L> = <W·L> cells exceeds the IntArray limit` and **no E-code** (none of
E20–E27 names the condition) — an implementation-specific outcome that REQ-E-6 does not define.
With the default `--max-cells 100000000` (REQ-E-24) the condition cannot be reached. A failure of
the environment (trace missing or unreadable, output not writable, allocation failure) is outside
the contract (REQ-E-6); the Kotlin CLI exits 1 with one line `core: <ExceptionName>: <reason>`,
which is likewise informative.

### 2.2 Output files

**REQ-E-8 (files).** On success the engine MUST write exactly two files,
`<prefix>.series.csv` and `<prefix>.summary.csv`. It MUST write to `<prefix>.series.csv.part`
and `<prefix>.summary.csv.part` and rename them to the final names only on success, so that a
failed run leaves no output file. Nothing else is written to `<prefix>`.

**REQ-E-9 (series header; a `disk` run).** For a `disk` run (`kvtrace 1`), `<prefix>.series.csv`
MUST begin with these six lines in this exact order, then the rows of REQ-E-10 (a `reach` run
writes the v2 series of REQ-E-28 instead):

```
koverage-coverage-series v1
trace_sha256=<hex>
area=<W>x<L>
radius_m=<r>
history=<K>
t,covered_cells,history_cells
```

`trace_sha256` is the lower-case hex SHA-256 of the trace file bytes as read.

**REQ-E-10 (series rows).** Immediately after the header there MUST be exactly `T` rows
`t,I(t),h(t)` for `t = 1…T` in ascending `t`, each field a canonical decimal integer
(REQ-E-13). If `T = 0` there are no rows (REQ-E-23).

**REQ-E-11 (summary header; a `disk` run).** For a `disk` run, `<prefix>.summary.csv` MUST
consist of exactly these thirteen lines, in this order, with no other line (a `reach` run writes
the v2 summary of REQ-E-28):

```
koverage-coverage-summary v1
trace_sha256=<hex>
area=<W>x<L>
radius_m=<r>
history=<K>
duration=<T>
total_cells=<W·L>
mode=<union|window_mean>
window_sum=<Nsum>
window_count=<C>
final_union_cells=<u(T)>
percent_num=<P>
percent_den=<D>
```

**REQ-E-12 (summary values).** `mode = union`, `Nsum = u(T)`, `C = 1` for `K ≤ 0`;
`mode = window_mean`, `Nsum = Σ_{t=K}^{T} w(t)`, `C = T − K + 1` for `K ≥ 1`.
`final_union_cells = u(T)` in both modes. `P = 100·Nsum`, `D = C·W·L`; the pair `(P, D)` MUST be
written **without reduction** (DEF-8). All fields are canonical decimal integers. The file
contains no floating-point number.

**REQ-E-13 (number formatting).** Every integer MUST be written as `0` or as `[1-9][0-9]*` — no
sign, no leading zero, no `+`, no space, no thousands separator, no exponent. Lines end with LF
and the file ends with LF; there is no CR, no BOM, no trailing space. Negative values never
occur: `area = WxL` with `W, L ≥ 1`; `radius_m`, `history` are the decimal forms of possibly
negative `K` only (the single place where a minus sign is legal: `history=-1`).

**REQ-E-14 (no floating point, no randomness).** The engine MUST NOT use floating-point
arithmetic, floating-point formatting, a locale, a clock or a random source on the path from
trace to output. Every value on that path is a natural number, an integer or a byte (PROP-15).
In a `reach` run the per-row reach is an integer column of the trace (DEF-13); the engine draws
no random number.

**REQ-E-15 (ties and boundary cases).** The following cases are consequences of DEF-1…DEF-8; the
engine MUST follow the rule given, and no implementation may add a special case:

| ID | Case | Rule |
|---|---|---|
| T1 | position exactly on a metre boundary, `x_cm = 300` | anchor `3` (integer division), not `2` |
| T2 | position inside a cell, `x_cm = 250` | anchor `2`; the disk is anchored at the cell's lattice point `(2, ·)` |
| T3 | cell at distance exactly `r` from the anchor | covered (`≤`, not `<`) |
| T4 | disk partly outside the grid | only cells of `G` count (clipped) |
| T5 | anchor on the far edge (`x_cm = 100·W`, anchor `W`) | allowed; `D` is the part of the disk inside `G` (e.g. `W = L = 10, r = 1, (1000, 550)` → 1 cell `(9,5)`); `r = 0` there → 0 cells |
| T6 | `r = 0` | `D = {c}` if `c ∈ G`, else `∅` |
| T7 | two devices in the same cell (or the same device twice) | counted once (union) |
| T8 | a cell marked at time `s` stays in the window until `t = s + K − 1` and leaves at `t = s + K` | `lo(t) = max(1, t−K+1)`; `window -= bucket[t−K]` when `t−K ≥ 1` |
| T9 | `t < K` | the window is over `s = 1…t` (partial) |
| T10 | `K = T` | one window: `Nsum = u(T)`, `D = W·L`, the same rational as `K ≤ 0` (L-8) |
| T11 | `K = 1` | `h(t) = I(t)`; `R` = mean over `t` of `100·I(t)/(W·L)` |
| T12 | `K ≤ 0` (any value: −1, −1000, 0) | union mode; the `history` value is echoed in the header, nothing else depends on it |
| T13 | `T = 0` or `N = 0` | valid; `I(t) = h(t) = 0` for every `t`, hence `T` rows `t,0,0` when `N = 0` and `T > 0`, and no rows when `T = 0` (REQ-E-23); `u(T) = 0`, `P = 0` |
| T14 | device on the far corner `(100·W, 100·L)` | anchor `(W, L)` outside `G`; the predicate decides (e.g. 10×10, `r = 1` → 0 cells); no special case |
| T15 | a time `t` with no movement (all devices at the same position) | `S(t) = S(t−1)`; `I(t)` and `h(t)` are still written for every `t`; the window still ages |
| T16 | a `reach_cm` that is not a multiple of 100 (e.g. `150`, `kvtrace 2`) | covered iff `d2 ≤ (reach_cm² div 10^4)` (e.g. `150` → `Q = 2`); the lattice disk of radius `reach_cm/100` m; `reach_cm = 100` gives exactly the `disk` model with `r = 1` (L-9) |
| T17 | `reach_cm = 0` | `Q = 0`: only the anchor cell, if the anchor is in `G` (the far edge `x_cm = 100·W` has anchor `W ∉ G`: 0 cells) |

**REQ-E-16 (input bounds).** The engine MUST produce exact results (no overflow, no wrap, no
saturation) for every input satisfying the envelope

```
V:  1 ≤ W, L ≤ 21 474 836;   0 ≤ T, N ≤ 999 999 999;   r an integer, 0 ≤ r ≤ 10^6 (disk);
    K ≤ 0 or 1 ≤ K ≤ T;    W·L ≤ 2^49 − 1;    101·T·W·L ≤ 2^63 − 1;    W·L ≤ maxCells
```

The first four clauses follow from the metadata grammars (REQ-T-4) and REQ-E-4/E-5. The clause
`101·T·W·L ≤ 2^63 − 1` replaces the output-dependent clause `100·Nsum + D ≤ 2^63 − 1` of
`spec 1.0.0`: because `Nsum ≤ T·W·L` and `D = C·W·L ≤ T·W·L` in every run (DEF-8), the new
clause implies the old one (L-7), and unlike the old clause it is a function of the trace header,
the settings and `maxCells` alone, so it is checked before the run. An input that satisfies the
grammars and E20–E23 but lies outside `V` MUST be rejected with **E25** (REQ-E-25); the result on
it is undefined. Inside `V` no intermediate value overflows any signed 64-bit integer and every
quantity fits the type shown in `L-7`: a fixed-width implementation is exact on every input in
`V`, and a `ℕ`-valued implementation (Rattle) agrees because the accepted domain is the same
(`E25`, PROP-21).

**REQ-E-17 (streaming and memory).** The engine MUST read the trace in a single pass in file
order and MUST NOT hold the trace in memory. Its working memory MUST be
`4·W·L + 8·(T+1)` bytes plus the input and output buffers (in Kotlin `last` as `IntArray(W·L)`,
`bucket` as `LongArray(T+1)`). The grid is bounded by `maxCells` (REQ-E-24): with the default
10^8 the allocation is at most 400 MB for `last`, plus `8·(T+1)` bytes for `bucket`. It MUST
stop at the first error (REQ-E-7).

**REQ-E-18 (metadata is opaque).** See trace-format REQ-T-16: the engine MUST NOT branch on
`generator`, `generator_version`, `params`, `seed`, `config_sha256`, `rng`, `source`,
`pool_sha256`, `reach_model`. (The reach column of a `kvtrace 2` trace is data, not metadata.)

**REQ-E-19 (determinism).** For the same trace bytes and the same settings the engine MUST write
the same two files, byte for byte, on every run and (SHOULD) on every platform: the output is a
function of (trace bytes, `--area`, `--range`, `--radius-m`, `--history`) alone.

**REQ-E-20 (unchanged inputs).** The engine MUST NOT modify or delete the trace file, and MUST
NOT write anything to the directory of the trace other than the two output files of REQ-E-8.

**REQ-E-21 (stdout).** The engine MAY print nothing to stdout; stdout is not part of the
contract and is not compared. Errors go to stderr (REQ-E-7).

**REQ-E-22 (messages; informative).** Examples: `core: E20: area 10x11 does not match the trace
area 10x10`; `core: E21: radius must be an integer in 0..1000000, was -1`; `core: E22: history 3
exceeds duration 2`; `core: E23: unknown range model 'foo'`; `kvtrace: E11 line 14: x_cm 1001
exceeds 100*W = 1000`; `kvtrace: E13 line 12: reach_cm 100000001 exceeds 10^8`;
`core: E25: 101*T*W*L exceeds 2^63-1`; `core: E26: grid 10001x10000 = 100010000 cells exceeds
max-cells 100000000`; `core: E27: --range disk with a kvtrace 2 trace`.

**REQ-E-23 (empty inputs).** If `T = 0` or `N = 0`: `S(t) = ∅` for every `t`, so `I(t) = h(t) = 0`
and the series file has the six header lines of REQ-E-9 (or the v2 header of REQ-E-28 for a `reach`
run; both include `t,covered_cells,history_cells`)
followed by exactly `T` rows `t,0,0` for `t = 1…T`: `T` rows `1,0,0 / 2,0,0 / … / T,0,0` when
`N = 0` and `T > 0`, and no rows only when `T = 0` (REQ-E-10); the summary file has `duration=T`,
`window_sum=0`, `window_count=1` (K ≤ 0) or `T−K+1` (K ≥ 1) as DEF-8 gives,
`final_union_cells=0`, `percent_num=0`, `percent_den=W·L` for `K ≤ 0`, `(T−K+1)·W·L` for `K ≥ 1`;
exit 0.

**REQ-E-24 (maximum grid size: `--max-cells`, E26).** `--max-cells <int>` is optional; its value
is an integer `m` with `1 ≤ m ≤ 2^49 − 1`; the default is `m = 100000000` (10^8 cells: the largest
case of the agreement corpus, class D, 10 000 × 10 000, and 400 MB of `last`). A value that is
not a canonical decimal integer or is outside `1…2^49 − 1`, and a trace whose grid `W·L` exceeds
`m`, MUST be rejected with **E26** (exit 2). `W·L = m` is allowed. The setting is part of `WF`
(DEF-12).

**REQ-E-25 (envelope check, E25).** After the parse and the checks E24, E20, E21, E22, E23, the
engine MUST test `101·T·W·L ≤ 2^63 − 1` (with `W`, `L`, `T` from the trace header) and reject an
input that fails with **E25** (exit 2), before E26 and E27. The test MUST be evaluated without
overflow (e.g. by division: with `M = (2^63 − 1) div 101 = 91 320 515 216 383 918` and `T ≥ 1`,
accept iff `W·L ≤ M div T`). The condition is part of `V` and of `WF`.

**REQ-E-26 (`reach` range model).** For a `kvtrace 2` trace and `--range reach` (the default for
that version), the engine MUST use the model of DEF-13 for the row `(t, k)` with `R = reach_cm`
of that row: the loop box of half-width `R div 100` around the anchor, clipped to `G` (DEF-10),
and the predicate `d2 ≤ (R·R) div 10^4`. `--radius-m` MUST NOT be given with `--range reach`, and
the trace MUST be `kvtrace 2`; a violation is **E27**.

**REQ-E-27 (trace version and range options agree, E27).** A `kvtrace 1` trace MUST be run with
`--range disk` (explicit or default) and `--radius-m` (required); a `kvtrace 2` trace MUST be run
with `--range reach` (explicit or default) and MUST NOT be given `--radius-m`. Any other
combination — `--range reach` with `kvtrace 1`, `--range disk` with `kvtrace 2`, `--radius-m`
with a `kvtrace 2` trace — MUST be rejected with **E27** (exit 2).

**REQ-E-28 (output files of a `reach` run).** A run with `--range reach` MUST write the output
files in the v2 layout of REQ-R-9. `<prefix>.series.csv` MUST begin with

```
koverage-coverage-series v2
trace_sha256=<hex>
area=<W>x<L>
range=reach
history=<K>
t,covered_cells,history_cells
```

followed by the `T` rows of REQ-E-10; `<prefix>.summary.csv` MUST consist of exactly these
thirteen lines

```
koverage-coverage-summary v2
trace_sha256=<hex>
area=<W>x<L>
range=reach
history=<K>
duration=<T>
total_cells=<W·L>
mode=<union|window_mean>
window_sum=<Nsum>
window_count=<C>
final_union_cells=<u(T)>
percent_num=<P>
percent_den=<D>
```

with the values of REQ-E-12 and the formatting of REQ-E-13; `trace_sha256` is the SHA-256 of the
bytes of the `kvtrace 2` file read. The v1 headers of REQ-E-9 and REQ-E-11 (with `radius_m=<r>`)
are written only by a `disk` run. There is no `radius` line in a v2 file: the reach is per row
and lives in the trace.

---

## 3. Reference algorithm

This is the algorithm the Rattle implementation proves and the Kotlin implementation may use
directly. It computes DEF-5, DEF-7, DEF-8 and DEF-9 exactly.

### 3.1 State

```
last   : array [0 .. W·L − 1] of ℕ,  initial 0              -- last[c] = last time c was covered
bucket : array [0 .. T]       of ℕ,  initial 0, bucket[0] = W·L
union  : ℕ = 0                                             -- # of cells with last ≥ 1
window : ℕ = 0                                             -- # of cells with last ≥ lo(t)  (K ≥ 1)
```

### 3.2 Step

```
for t = 1 .. T:
    if K ≥ 1 and t − K ≥ 1:  window ← window − bucket[t − K]
    for each row (t, id, qx, qy) of time t, id ascending:
        (ax, ay) ← (qx div 100, qy div 100)
        for i = max(0, ax − r) .. min(W − 1, ax + r):          -- empty if the lower bound > upper
          for j = max(0, ay − r) .. min(L − 1, ay + r):
            if (i − ax)² + (j − ay)² ≤ r²:                      -- = inDisk(r, anchor, (i,j))
                c ← i·L + j
                if last[c] ≠ t:
                    old ← last[c]
                    if old = 0: union ← union + 1
                    bucket[old] ← bucket[old] − 1
                    last[c] ← t
                    bucket[t] ← bucket[t] + 1
                    if K ≥ 1 and old < max(1, t − K + 1): window ← window + 1
    covered ← bucket[t]                                        -- = I(t)
    write series row (t, covered, if K ≥ 1 then window else union)
```

After the loop:

```
if K ≥ 1:  window_sum ← Σ_{t = K}^{T} series[t].history_cells ;  window_count ← T − K + 1 ; mode ← window_mean
else:      window_sum ← union                                 ;  window_count ← 1         ; mode ← union
P ← 100 · window_sum ;  D ← window_count · W·L ;  final_union_cells ← union
write the summary (REQ-E-11, REQ-E-12)
```

For a range model (DEF-10) the inner test becomes: `(i, j)` in the clipped box of
`box(qx, qy)` and `covers(qx, qy, i, j)`; for the disk, `box` is the loop range above. For a
`kvtrace 2` row the reach is `R = reach_cm` of that row; the loop bounds are
`i = max(0, ax − R div 100) … min(W−1, ax + R div 100)` (the same for `j`), and the test is
`d2 ≤ (R·R) div 10^4` (DEF-13, PROP-20); the `disk` run is the case `R = 100·r` (L-9).

### 3.3 Argument that the algorithm equals the definitions

**Invariants after time `t` has been processed** (for every `c ∈ G`, `v = 0…t`):

- **I1**  `last[c] = last(t, c)` (DEF-7);
- **I2**  `bucket[v] = #{c : last(t, c) = v}` (DEF-7, L-4);
- **I3**  `union = #{c : last(t, c) ≥ 1} = u(t)` (DEF-7, L-2);
- **I4**  `window = #{c : last(t, c) ≥ lo(t)} = w(t)` for `K ≥ 1` (L-2);
- **I5**  `bucket[t] = |S(t)| = I(t)` (DEF-5).

*Base `t = 0`.* `last[c] = 0 = last(0, c)`; `bucket[0] = W·L = #{c : last(0,c) = 0}` and
`bucket[v] = 0` for `v > 0`; `union = window = 0` and `lo(0) = 1` so no cell has `last ≥ 1`.
All of I1–I4 hold; I5 is vacuous.

*Step `t − 1 → t`.* Two movements.

(a) *The threshold moves.* By `L-3`, `lo(t) = lo(t−1)` or `lo(t) = lo(t−1) + 1`, the second iff
`t − K ≥ 1`, and then `lo(t−1) = t − K`. In the second case the algorithm subtracts
`bucket[t−K] = bucket[lo(t−1)] = #{c : last(t−1, c) = lo(t−1)}` (by I2); those are exactly the
cells counted in `window` (I4 at `t−1`) whose last value now falls below `lo(t)`. No other cell's
membership changes: cells with `last(t−1,c) ≥ lo(t)` keep it, cells with `last(t−1,c) < lo(t−1)`
were not counted. So after this line `window = #{c : last(t−1,c) ≥ lo(t)}`. In the first case
(`lo(t) = lo(t−1)`) the subtraction is not executed, and the same identity holds trivially.

(b) *The rows of time `t` are marked.* Each row marks the cells of `D(r, anchor(q))` (DEF-3) by
the predicate test; the loop ranges are exactly the cells within `r` in each coordinate, clipped to
`G`, and cells outside the range fail the predicate (`|i − ax| > r ⇒ d2 > r²`), so the marked set
is `S(t)`'s contribution of this row (PROP-1). A `kvtrace 2` row is the same argument with
`R = reach_cm`, `Q(R)` and the box of half-width `R div 100` (DEF-13, PROP-20): a cell outside
the box has `|i − ax| > R div 100`, hence `(R div 100 + 1)² > Q(R)` and `d2 > Q(R)`. For a cell `c` of that row:
- if `last[c] = t` it was already marked at time `t` by an earlier row or an earlier visit in this
  row: nothing changes (this is what makes the union a set, T7);
- else `old = last[c] = last(t−1, c)` is replaced by `t`: `bucket[old]` decreases by one,
  `bucket[t]` increases by one (I2 preserved), `union` increases iff `old = 0`, which is exactly
  the case `c` was never covered before (I3, L-2), and `window` increases iff `old < lo(t)`,
  which is exactly the case `c` was not counted before and now has `last = t ≥ lo(t)` (I4, L-3);
  cells with `old ≥ lo(t)` were already counted.
After all rows of time `t`, every cell with `last(t, c) = t` was marked exactly once in the
`if last[c] ≠ t` branch, so `bucket[t] = #{c : last(t,c) = t} = |S(t)|` (I5, L-4), and I1–I4 hold
by the two movements above.

*The written row.* `covered = bucket[t] = I(t)` (I5). The history column is `window` = `w(t)`
(I4) for `K ≥ 1` and `union` = `u(t)` (I3) for `K ≤ 0` — that is `h(t)` of DEF-8.

*The summary.* `window_sum` is the sum of the written `h(t) = w(t)` over `t = K…T` (K ≥ 1) or
`u(T)` (K ≤ 0), and `window_count` is `T−K+1` or 1 — exactly `Nsum` and `C` of DEF-8. `P = 100·Nsum`,
`D = C·W·L` by DEF-8. Thus the written bytes are `emit(abs(···))` (DEF-9, DEF-11). ∎

*Termination.* The loops are bounded: `t` runs `1…T`; `i` and `j` range over an interval of at
most `2r+1` values (empty if the bounds cross) — `2·(R div 100) + 1 ≤ 2·10^6 + 1` for the reach
model; each row is read once; `length (cells) = W·L`. So the algorithm is total on WF
(PROP-9).

*Cost.* `O(Σ_t Σ_k π r²)` cell tests plus `O(1)` per time step for the history
bookkeeping.

---

## 4. Properties

`must` = required for the verification claim; `should` = valuable and
deferrable without weakening the core claim. Every property is stated over `WF` (DEF-12). Each
`must` property except PROP-20 is proved in Rattle (AnTT) and checked by the Kotlin tests named
in the last column; the test identifiers are those of `conformance.md`. PROP-20 (the `reach`
model) is outside the proof — the proof claim covers the fixed-radius model,
`--range disk` on a `kvtrace 1` trace.

| ID | Property | Links | Class | Priority | Checked by |
|---|---|---|---|---|---|
| PROP-1 | (FC-1) Marking a disk sets exactly the cells of `D(W,L,r,a)` in `G`: cell `(i,j) ∈ G` is marked for a device at `q` iff `inDisk(r, anchor(q), (i,j))`; the loop range is exactly the cells within `r` in each coordinate, clipped to `G` | DEF-3, DEF-2, REQ-E-15 T1–T6 | FC | must | TC-6…TC-9, TC-13 |
| PROP-2 | (FC-2) After the rows of time `t` are processed, `bucket[t] = I(t)` and every cell of `S(t)` has `last = t` | DEF-4, DEF-5, DEF-7 | FC | must | TC-2, TC-7, TC-8 |
| PROP-3 | (FC-3) After time `t` the state satisfies I1–I5 of §3.3; `union = u(t)` and `window = w(t)` | DEF-6, DEF-7, §3.3 | FC | must | TC-2, TC-8, TC-10, TC-11 |
| PROP-4 | (FC-4) `window_sum` and `window_count` equal the abstract formulas of DEF-8: `u(T)` and 1 for `K ≤ 0`; `Σ_{t=K}^{T} w(t)` and `T−K+1` for `K ≥ 1` | DEF-8 | FC | must | TC-2, TC-10, TC-11 |
| PROP-5 | (FC-5) The summary reports the exact rational: `percent_num = 100·Nsum`, `percent_den = D`, unreduced; the engine performs no division and no decimal formatting | DEF-8, REQ-E-12, REQ-E-13 | FC | must | TC-2, TC-3, TC-12 |
| PROP-6 | (FC-6) `disk_count(r) = card(D_r(0)) = 4r + 1 + 4·Σ_{k=1}^{r} isqrt(r² − k²)` over ℤ², and the bound of L-6 | L-6, DEF-3 | FC | must | TC-5 |
| PROP-7 | (FC-7) For `K = T` the result equals the `K ≤ 0` result: same `Nsum`, same `D`, same rational (the `mode` label differs) | L-8, DEF-8 | FC | must | TC-10 |
| PROP-8 | (FC-8) `parse` accepts exactly the canonical `kvtrace 1` and `kvtrace 2` texts, rejects a malformed text with the specified `E01`–`E13` code and precedence, and `parse(writer(τ)) = τ` for well-formed `τ` | REQ-T-1…REQ-T-8, REQ-T-15, REQ-T-19…REQ-T-26, DEF-12 | FC | must | TC-15…TC-25, TC-69 |
| PROP-9 | (FC-9) Every pure function terminates and does not panic on `WF`; on a non-well-formed input `main` exits 2 (4 for `E23`) with one error line and writes no output file, including the `E25`, `E26` and `E27` inputs | DEF-12, REQ-E-6, REQ-E-7, REQ-E-8, REQ-E-24…REQ-E-27 | FC | must | TC-22…TC-29, TC-71 |
| PROP-10 | (FC-10) End to end: for every well-formed `kvtrace 1` input and settings with `--range disk` (the fixed-radius model), the bytes `main` writes are `emit(abs(…))` (DEF-9, DEF-11) — the v1 files of REQ-E-9/REQ-E-11 — or the single error line, and the exit code is 0 / 2 / 4 as REQ-E-6; the `reach` model (`kvtrace 2`) is outside the proof (PROP-20) | DEF-9, DEF-11, REQ-E-9…REQ-E-12 | FC | must | TC-2, TC-3, TC-14…TC-29 |
| PROP-11 | (INV-1) Every cell index written, `c = i·L + j`, is `< W·L`; no out-of-bounds access to `last` or `bucket` | L-5, DEF-1, REQ-E-17 | INV | must | TC-30 |
| PROP-12 | (INV-2) `0 ≤ I(t), h(t) ≤ W·L`; `0 ≤ percent_num ≤ 100·percent_den` (i.e. `Nsum ≤ D`); counts are monotone in the number of devices, in `r`, and in `K` (for `K ≤ t`) | DEF-5, DEF-7, DEF-8 | INV | must (bounds), should (monotonicity) | TC-31 |
| PROP-13 | (INV-3) All integer arithmetic fits the word type: the bounds of L-7 and REQ-E-16 hold under `V` (including `Q(R) ≤ 10^12`, `R·R ≤ 10^16 < 2^54` for `R ≤ 10^8`, L-9) | L-7, L-9, REQ-E-16 | INV | must | TC-30, TC-32 |
| PROP-14 | (INV-4) Times are `1…T` in order, one record per `(t, id)`; `bucket[t−K]` is subtracted from `window` once when `t−K ≥ 1`, and every cell of `S(t−K)` leaves the window exactly then | REQ-T-7, L-3, §3.2 | INV | must | TC-4, TC-10, TC-15 |
| PROP-15 | (INV-5) The engine uses no floating point and no RNG: every value on the path from trace to output is an integer or a byte | DEF-1…DEF-11, REQ-E-14 | INV | must | TC-33 |
| PROP-16 | (PR-1) Random Direction with specular reflection preserves the uniform distribution of the position | `generators/random-direction.md` | PR | should | TC-41 |
| PROP-17 | (PR-2) Random Waypoint stationary density `6x(W−x)/W³` (1-D exact; 2-D product approximation) with the discrete-time uniform component `q ≈ 1/(E[n]+1)` | `generators/random-waypoint.md` | PR | should | TC-38 |
| PROP-18 | (PR-3) Capsule area `πr² + 2rvT` and the lattice–area identity `E[#((A+u) ∩ ℤ²)] = area(A)`; so `E[R] = 100(πr² + 2rvT)/(W·L)` under a uniform sub-cell offset, with the centimetre quantisation bound | `architecture.md`, L-1 | PR | should | TC-34 |
| PROP-19 | (PR-4) The estimator is unbiased; the Hoeffding bound holds for values in `[0, 100]` | `architecture.md` DRV-2 | PR | should | — (experiment driver) |
| PROP-20 | (FC-11) The `reach` model marks exactly `{ c ∈ G : d2(c, anchor(q)) ≤ (R·R) div 10^4 }` for a row at `q` with reach `R`; the loop box of half-width `R div 100` contains every such cell; `inReach(100·r) = inDisk(r)` (L-9). **Outside the proof:** the proved engine implements the fixed-radius model only; the Rattle engine parses `kvtrace 2` and validates the column (`E13`) and then refuses the model (exit 1, `core: the reach model is not implemented in this build`); the `reach` model is implemented and tested in the Kotlin engine only | DEF-13, L-9, REQ-E-15 T16, T17, REQ-E-26 | FC | outside the proof | TC-70, TC-72 (Kotlin engine) |
| PROP-21 | (FC-12) On an input that satisfies the grammars and E20–E23 but is outside `V` (`101·T·W·L > 2^63 − 1`), or whose grid exceeds `maxCells`, or whose trace version and range options disagree, `main` exits 2 with `E25`, `E26` or `E27` (in that order) and writes no output file | REQ-E-24…REQ-E-27, DEF-12, PROP-9 | FC | must | TC-71 |

Counting: 11 `must` functional (PROP-1…PROP-10, PROP-21), 5 `must` invariants
(PROP-11…PROP-15, with PROP-12's monotonicity clause `should`), 4 `should` probabilistic
(PROP-16…PROP-19), and one property **outside the proof**: PROP-20, the `reach` model. PROP-10 is the theorem; PROP-1…PROP-9 and PROP-21 are its lemmas;
PROP-15 is by construction. The proved properties are those of `kvtrace 1` with `--range disk`,
i.e. the **fixed-radius model** (one radius `R` for the whole run, given as an input); PROP-16…
PROP-19 are `should` and rest on simulations today. The Rattle engine parses `kvtrace 2` and
validates its column (`E13`) and the version/range checks (`E27`), and refuses the `reach` model
with exit 1 (`core: the reach model is not implemented in this build`).
All properties are stated over `WF` and do not mention `f32`/`f64`,
`Float`, `Double` or `random` (PROP-15 is checked by a textual search of the engine's sources for
exactly those names).

---

## 5. Trusted base

Stated as seL4 states it: what is assumed, and nothing else. Everything else is proved.

| # | Trusted item | Content | How it is checked in this project |
|---|---|---|---|
| TB-1 | **Rattle/AnTT toolchain** | the AnTT kernel, elaborator, cache and interface; the front end (source → MIR); the definitions (MIR semantics, program logic, theorem statements, standard-library contracts); the driver; the `rattle` executable and its bootstrap; Bazel, its rules, caches and SHA-256 | pinned commit; vendored source with SHA-256; clean-cache CI builds; `NAME.verdict.axioms` inspected and quoted; the spec files are small and reviewed line by line |
| TB-2 | **Machine and OS** | the model of x86-64 and Linux 6.18 (tested, not proved); x86-64-v3 with AVX2; no debugger; no writes through `/proc`; fds 0–2 open; enough resource limits; no seccomp filter blocking a needed call | stated as an assumption; the development machine is an ordinary Ubuntu x86-64 desktop |
| TB-3 | **The definitions of the spec** | that the AnTT statements say what this chapter says they say | the AnTT `specs/` library is short (target < 300 lines for the engine); reviewed by a second reader; the statements use the notation of this chapter |
| TB-4 | **The trace** | every byte of input comes from a generator (unverified) or a converter (unverified), and, in `kvtrace 2`, the reach column from the reach layer (unverified); only **well-formedness** is checked by verified code | generators validated statistically and against BonnMotion / the ONE; the quantisation rule is a generator test (TC-16); the reach layer is a generator-layer test (TC-72); well-formedness checked by the parser (PROP-8) |
| TB-5 | **Randomness** | **none in the engine.** The sampled reach of a range model is an integer column of the trace (`range-models.md` §5): the engine draws nothing. i.i.d.-uniform draws of the generators are assumed only in the optional probabilistic properties PROP-16…PROP-19 | the engine has no RNG (no PRNG state in the abstract output, PROP-15; no random call on the trace-to-output path, REQ-E-14); the reach is checked as an integer `≤ 10^8` (E13) |
| TB-6 | **Floating point** | **none in the engine**: positions are integers in centimetres (DEF-2, L-1), the reach is an integer in centimetres (DEF-13), all engine arithmetic is integer, the engine produces no decimal | types in the engine (no `f32`/`f64`, no `Double`); the quantisation error is bounded by L-1; the experiment driver's decimal formatter is outside |
| TB-7 | **I/O and text** | the Linux system-call interface and the file system; a contract about IO describes the program's system calls, not what ends up on disk; the trace is a file produced by another program; the output encoding is verified by the emitter, the trace grammar by the parser; **the I/O shell of the Rattle CLI is trusted, not proved**: `kcore/cli/src/main.rt` lines 345–361 (`errWrite`, 17 lines) and 499–578 (`main`, 80 lines), 97 lines — `parseArgs`'s result being used, `fs::read`, `run` being called, the `.part` names and the renames, the two `fs::write`s, the error line reaching fd 2, the exit status and the file system itself. No claim rests on `Exits`, `IsProduced` or `IsRefused` of `specs/Io.antt` (two sentences of that file are known to be wrong as a specification); the golden runs and the refusal runs exercise the shell as tests | the parser and emitter are verified code (PROP-8, PROP-10); the pure `run()` (argument parsing, parse, checks, core, emit) is proved; the shell is read (97 lines) and the golden hashes and E20/E22/E13 cases are regression tests; disk errors are system-call failures, outside the model |
| TB-8 | **The agreement harness and corpus** | the differential script, the corpus, the CI job (all unverified code); the claim is "on every trace in the corpus that both engines implement", not "on every trace" | the harness is short and reviewed; it prints and hashes both outputs; the corpus contains traces not produced by the generators |
| TB-9 | **The Kotlin twin, JVM, Kotlin compiler** | for the twin's own outputs; the twin is not verified | the twin is held to the spec by the V&V vectors and the corpus; JDK 21 and Kotlin 2.1.20 are the build's toolchain |
| TB-10 | **The translated Mathlib** (only for PROP-16…PROP-19) | the AnTT translation of Lean's Mathlib; statements differ from Lean's; some theorems are missing | used only for the optional probabilistic proofs; each cited theorem checked against its TRUST.md; fallback: prove directly over AnTT's ℝ or in Isabelle/HOL |

**What is explicitly not claimed:** time, memory or side channels; termination of the IO `main`
(only the pure functions are total); that files on disk contain the bytes (only that the system
calls record them); that a trace is a faithful simulation of any mobility model; that the Kotlin
twin is correct; that the specification is correct (argued, not proved); that the generators are
correct; **the `reach` model of a `kvtrace 2` trace** (DEF-13, PROP-20): it is implemented and
tested in the Kotlin engine only and is outside the proof — the proof claim is
for the **fixed-radius model** (one radius `R` for the whole run, given as an input, `--range
disk`); anything about platforms other than x86-64 Linux for the proved engine; the results of
the experiment driver (its statistics are unverified, `architecture.md` §4).

**The theorem**, with `α` the abstraction maps of §3: for all `kvtrace 1` byte texts `b`
and settings `p` with `WF(p, b)` and `--range disk` (the fixed-radius model), if `main` reads
exactly `b` from its trace file and its system calls succeed,
then `main` writes exactly `emit(abs(p, parse(b)))` and exits 0; and on any input not in `WF` it
writes the single error line and exits 2 (or 4 for `E23`; the envelope, max-cells and
range/version checks are the `E25`, `E26` and `E27` exits of the same rule). A `kvtrace 2` trace
whose settings pass those checks is refused by the Rattle build with exit 1
(`core: the reach model is not implemented in this build`, `Refusal::Reach`) and no output file:
the `reach` model is outside the proof (PROP-20). The I/O shell of `main` (97 lines) is
trusted (TB-7); the pure `run()` is what the contract is about. The chain is parse (PROP-8) → mark
(PROP-1, PROP-2) → history (PROP-3, PROP-14) → metric (PROP-4…PROP-7) → emit (PROP-5, PROP-10),
with the invariants PROP-11…PROP-15 beside them. The theorem is at the MIR level; Rattle's backend
theorem carries it to the x86-64 executable for programs without foreign code. Nothing in the
engine uses `unsafe` or foreign code; a foreign call's contract becomes an axiom and voids the
program-level guarantee (TB-1).
