# Koverage

Koverage is a simulator for wireless coverage by moving vehicles on industrial sites. It treats every
cell of an area as a possible battery device and measures how much of the area the vehicles cover
within a time window.

This is **version 1.0.0**. It works in two steps:

1. A **trace generator** writes the movements of the vehicles to a file.
2. The **coverage core** reads that file and calculates the coverage. The core exists twice, in
   Kotlin and in Rattle. The Rattle version is proved correct for a fixed radius; its file reading
   and writing (97 lines) is trusted, not proved. Both versions are compared on the same test cases.

## Parts

The containers of Koverage and how they connect, in the style of a C4 container diagram:

```mermaid
flowchart LR
    user(["Researcher<br/><i>[Person]</i>"])
    ext["BonnMotion, the ONE,<br/>recorded GPS tracks<br/><i>[External]</i>"]

    subgraph koverage["Koverage [Software system]"]
        driver["<b>Experiment driver</b><br/><i>[Kotlin]</i><br/>seeds, runs, mean, SD, 95 % CI"]
        gen["<b>Trace generators</b><br/><i>[Kotlin, Python]</i><br/>seven mobility models"]
        conv["<b>Converters</b><br/><i>[Python]</i><br/>external movement to traces"]
        reach["<b>Reach layer</b><br/><i>[Kotlin]</i><br/>sampled range models"]
        trace[("<b>Trace file</b><br/><i>[kvtrace 1 / kvtrace 2]</i>")]
        kcore["<b>Coverage core</b><br/><i>[Kotlin]</i><br/>readable twin"]
        rcore["<b>Coverage core</b><br/><i>[Rattle]</i><br/>proved twin, fixed radius"]
        harness["<b>Diff harness</b><br/><i>[Python]</i><br/>compares the two cores"]
    end

    results[("Results<br/><i>[CSV]</i>")]

    user -- "configuration file" --> driver
    user -- "configuration line" --> gen
    ext --> conv
    driver -- "runs" --> gen
    gen -- "writes" --> trace
    conv -- "writes" --> trace
    driver -- "for a sampled<br/>range model" --> reach
    reach -- "adds reach_cm" --> trace
    trace --> kcore
    trace --> rcore
    driver -- "runs" --> kcore
    kcore --> results
    rcore --> results
    harness -.-> kcore
    harness -.-> rcore

    classDef person fill:#08427b,stroke:#052e56,color:#fff
    classDef container fill:#438dd5,stroke:#2e6295,color:#fff
    classDef proved fill:#2e7d32,stroke:#1b5e20,color:#fff
    classDef external fill:#999,stroke:#6b6b6b,color:#fff
    classDef data fill:#fff,stroke:#2e6295,color:#000
    class user person
    class driver,gen,conv,reach,kcore,harness container
    class rcore proved
    class ext external
    class trace,results data
```

The green container is the one with a machine-checked proof. The trace file is the only thing that
crosses from the generators to the cores, so the two sides can be tested separately. The details
are in `spec/architecture.md`.

## Folders

| Folder | Content |
|---|---|
| `doc/` | guides: toolchain, building, testing |
| `spec/` | the specification, which is normative |
| `kotlin/` | trace generators, coverage core and experiment driver in Kotlin |
| `rattle/` | the proved coverage core in Rattle |
| `tools/` | Python tools: IKTM trace generator, converters from and to other simulators |
| `diffharness/` | test cases that compare the two cores, with the expected results |
| `toolchain/` | compilers; not part of the repository, see `doc/toolchain.md` |

## Mobility models

| Model | Origin |
|---|---|
| Random Waypoint, Random Direction, Gauss-Markov, Boundless, Smooth Random | published generic models |
| Enterprise | Amiri et al., "A Specialised Synthetic Mobility Model Based on Real-World Traces", ITNAC 2024, doi:10.1109/ITNAC62915.2024.10815387 |
| IKTM | replays trips from a prepared pool file |

Traces of BonnMotion, the ONE and recorded trajectories can be converted. The rules and sources of
each model are in `spec/generators/`.

## Start here

1. `spec/README.md`: what is calculated, and the reading order.
2. `doc/building.md`: build it and run a first simulation.
3. `doc/testing.md`: run the tests and the proof.

## How it is developed

Koverage 1.0.0 is developed from a specification. The files in `spec/` define every rule, input,
output and test case down to the exact bytes, and they are normative: where the code and the
specification disagree, the code is wrong. The specification was written from the SmartIoT 2025
code and from the published papers of the mobility models (`spec/README.md`).

Because the specification is this exact, generative AI can write the code from it, write and run
the tests, and review the result, and every claim can still be checked without trusting whoever
wrote the code: the tests and the expected results come from the specification, the two cores are
compared on the same test cases, and the Rattle core is proved against the properties the
specification states. A change starts in the specification, with a version bump, and then goes
into the code.

## History

Koverage was first written in Python around 2023. In 2024 its simulation core was rewritten in
Kotlin for speed. The same year, our first industrial mobility model, the Markov-based Enterprise
model, was published at ITNAC 2024 (see the table above); its first implementation was in this
Kotlin version, which was then used in the SmartIoT 2025 paper:

> Max Amiri, David Eyers, and Morteza Biglari-Abhari, "Energy-Efficient Communication and
> Localisation Protocol for Industrial IoT Devices", *9th IEEE International Conference on Smart
> Internet of Things (SmartIoT 2025)*, Sydney, Australia, November 2025.

Version 1.0.0 splits the simulator into two components: trace generators, which write the
movements of the vehicles, and a coverage core, which calculates the coverage from those traces.
It is written in Kotlin [1] and Rattle [2]. The Rattle version of the core makes a machine-checked
proof of its correctness possible.

The mobility models were changed and improved along the way, so the results of the earlier
version are not comparable with this one. The earlier code is on the branch `SmartIoT2025`.

[1] JetBrains, *Kotlin*, https://kotlinlang.org
[2] Anthropic, *Rattle*, https://github.com/anthropics/rattle

## Licence

MIT, see `LICENSE`.
