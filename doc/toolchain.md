# Toolchain

The toolkits sit in `toolchain/`, which Git ignores; only Gradle uses its own shared folder.

| Part | Version | Where |
|---|---|---|
| JDK | 21 | `toolchain/jdk-21` |
| Gradle and its downloads (Kotlin 2.1.20) | 8.10.2 | `~/.gradle`, Gradle's own shared folder |
| Rattle | commit 3237c149 | `toolchain/rattle`; its path is in `rattle/MODULE.bazel` |
| Bazel | the version in `rattle/.bazelversion` | its downloads and build cache in `toolchain/bazel-home` |

Also needed on the computer: Bazelisk and Python 3 (standard library only). The Kotlin part builds
without Bazel and Rattle.

## Set up from nothing

Unpack a JDK 21 into `toolchain/jdk-21` and clone Rattle into `toolchain/rattle` at the commit above.
Then, from the root of the repository:

```sh
export JAVA_HOME="$PWD/toolchain/jdk-21"
```

Gradle and Kotlin are downloaded at the first build. For the Rattle part, set
`HOME="$PWD/toolchain/bazel-home"` for the `bazel` command, so that its cache stays in the folder too.

## Python version

The IKTM traces name the Python and C library versions that made them, so their SHA-256 depends on
them. The recorded hashes are for Python 3.14.9. With another version, `make_corpus.py --check`
reports the six `A2-iktm-*` cases as different, and nothing else.
