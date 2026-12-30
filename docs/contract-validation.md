# Export contract validation

The current build targets Minecraft 1.21.4 and Java 21. The reference builds
use Fabric Loader 0.16.14 with Fabric API 0.119.4+1.21.4, or NeoForge 21.4.161.
Both use Architectury 15.0.3. NeoForge requires JEI 20.0.0.4. [JEI dropped Fabric support for this release](https://www.curseforge.com/minecraft/mc-mods/jei/files/6557699).
Fabric uses [REI 18.0.815](https://maven.shedaniel.me/me/shedaniel/RoughlyEnoughItems-fabric/18.0.815/) when installed. Follow the separate porting
guide for other Minecraft versions and loaders. [Build versions](../gradle.properties) · [Porting guide](version-porting.md)

| Document | Current producer | Current schema validation | Prior format |
| --- | --- | --- | --- |
| Manifest | `mcmods-export/v1` | v1 | Unknown majors rejected |
| JEI category index | `mcmods-jei-categories/v7` | v7, including explicit template omission | v6 has a separate legacy schema; select by declared version |
| JEI templates / bindings | collection and record v2 | v2 | Unknown majors rejected |
| Advancement index | `mcmods-advancements/v2` | v2 displayed non-recipe filtering and counts | v1 is not relabeled as v2 |
| Natural generation | `mcmods-natural-generation/v2` | v2 normalized entries, partial data, and string category identifiers | v1 categories are not interpreted as v2 entries |
| Loot tables | `mcmods-loot-tables/v2` | v2 definitions, missing counters and recursive pools | v1 is not interpreted as complete v2 pools |

Each exported advancement carries a `rewards` field. The 1.21.4 writer emits an object with experience, loot and recipes, even for empty rewards. The shared schema also accepts the 1.20.1 empty value `null`.

## Build and contract checks

Run the wrapper from a clean checkout with JDK 21. The wrapper pins Gradle 8.8
and verifies its distribution checksum. Python 3.12 runs the contract checks
and the legacy ordering diagnostics tests. [Wrapper configuration](../gradle/wrapper/gradle-wrapper.properties) · [GitHub Actions](https://github.com/mcmods-cn/mcmods_exporter/actions/workflows/contracts.yml)

```sh
./gradlew --no-daemon clean :common:test :fabric:build :neoforge:build
python -m pip install -r tools/requirements-contracts.txt
python tools/check_export_contracts.py
./gradlew --no-daemon :common:verifyVanillaContracts
python tools/check_export_contracts.py --vanilla-probe common/build/vanilla-contracts
python -m unittest discover -s tools/audit/sys48-contract -p 'test_*.py'
```

On Windows use `gradlew.bat` with the same Gradle arguments. The release JARs
are under `fabric/build/libs/` and `neoforge/build/libs/`. The successful `loaders` job attaches the two remapped JARs and `SHA256SUMS` in the workflow artifact `mcmods-exporter-<commit>`. After extracting it, run `sha256sum -c SHA256SUMS` in the artifact directory.

For a real game `all` export, preserve the ZIP unchanged, record its SHA256 and
unpack it into a separate directory. Validate the directory without renaming
schema versions or filling in missing documents:

```sh
python tools/check_export_contracts.py --export-root /path/to/unpacked-export
```

This command validates the manifest, capabilities, registries, translations,
tags, ingredients, recipes, displayed advancements, worldgen catalogs, block
entity models and resource index. It checks entity metadata and referenced
OBJ files, generated PNG framing, and each JEI background's pixel dimensions. It also joins each v7
category to its collections, checks counts and the omission policy, and resolves
each binding to the declared slot of the template in that category. The mod,
key-mapping and item registries each have their own ID rules. Their declared
counts must match their entries. The capability loader, Minecraft version,
profile and format must agree with the manifest. Recipe summaries and bindings
must carry `ordered` explicitly. Values are true for shaped, false for shapeless
and null for unknown or inapplicable ordering.
The complete-export check requires a supported Minecraft version and loader,
`profile=all`, `status=complete`, finished stages and an empty error list with
`error_count=0`. Diagnostics identify the missing file or the failing schema
path and rule.

The bundled examples are synthetic wire-contract samples. Store JUnit, schema
checks, actual game serialization, API/database import, queue/Worker execution,
independent review, anonymous browser rendering and launcher verification as
separate results. Preserve earlier failures and environment errors when rerunning.

## Validated source and artifacts

The following historical hashes, timings and client runs belong to the 1.20.1
Fabric/Forge branch. They do not establish 1.21.4 runtime compatibility.
On this branch the test suite uses JEI 20.0.0.4's real slot implementation
on the test classpath. The game supplies the JEI implementation in production.
Keep the two release JARs separate even though their filenames are identical.

The 2026-11-23 builds and development-client exports are tied to exporter
source `5d058d38984c26ee1eb96cf29bdd92dc32617f4b`. A clean source archive
built with Temurin 17.0.21.1 and Gradle 8.8 passed 77 JUnit tests with zero
skips. The Python suite passed 45 synthetic checks, 54 checks with each of
the two unmodified development-client ZIPs, and two ordering diagnostic tests.
The artifact digests and evidence below identify that source revision for
later documentation-only revisions. [Validated source](https://github.com/mcmods-cn/mcmods_exporter/commit/5d058d38984c26ee1eb96cf29bdd92dc32617f4b)

| Artifact | Size in bytes | SHA-256 |
| --- | ---: | --- |
| Fabric remapped JAR, version 0.10.2 | 302,340 | `4075257837c10037e28ca17bee60f6ca3ac06202c069ccf3088791a4e3b50c78` |
| Forge remapped JAR, version 0.10.2 | 306,030 | `9d33a2e0070d65c3b0ed96d622f8bcd8967ae751061d25b5246b08f1337616e1` |
| Fabric development export `minecraft-20261123-220043-817.zip` | 57,555,352 | `31a50489c64c63ee843f350ad84a0c1668dffecd3229795b1389cdca651782e1` |

Two fresh standard profiles identified the installed remapped JARs. An
in-world export using an installed release JAR remains pending and requires an
authorized Minecraft Launcher session. The ZIP in the table came from a
Fabric development client exporting the `minecraft` namespace with the `all`
profile.

An isolated HTTPS website using backend `db0acc9` and frontend `a71d99f`
accepted that same ZIP. Resuming the interrupted upload preserved the upload
ID, and repeated completion preserved one import binding. JetStream recorded
one delivery, one acknowledgement and no redelivery. The browser verified
anonymous access was denied before independent approval and rendered an item
and a recipe afterward. An earlier run exercised local fallback when the
existing test broker lacked capacity for a stream. The successful JetStream
results came from a fresh isolated stack. Retain the ZIP digest, source
commits and review results when repeating this gate against an owned project.
[Site verification and pending deployment checks](https://github.com/mcmods-cn/mcmods-cn-backend/blob/main/docs/governance.md#当前版本与验收)

## Producing a package from a checkout

Use JDK 21 and a disposable singleplayer world. Install Architectury API 15.0.3 and
the remapped JAR for the selected loader in a separate launcher profile. NeoForge
requires JEI 20.0.0.4. Fabric requires Fabric API. For layout and ingredient export,
install REI 18.0.815 and its dependencies on Fabric. The development client uses
`:neoforge:runClient` or `:fabric:runClient` with the matching viewer and target mods
in the subproject's `run/mods/`. Keep the exporter itself out of that development folder.

Enter the world, wait for the viewer and run `/mcmods_export <modid> all`.
Record the source commit, loader, viewer version, input mod hash, command, ZIP hash
and manifest outcome. Full-profile validation requires viewer output.
In singleplayer, compare registered IDs with the server datapack after applying
configured exclusions. Remote clients may receive only recipe book displays.
Check the `recipes` and `jei_layouts` capabilities before assessing completeness.
The vanilla probe runs against the mapped game's actual datapack and client resources
in its own JVM. It covers registration, normalized recipes, component properties and
resource dependencies. It supplies vanilla provenance locally and skips live rendering.

The earlier 0.10.2 remapped JARs from `3ad1dd8` were installed in fresh
Minecraft 1.20.1 profiles. Fabric Loader 0.16.14 and Forge 47.4.21 each identified
`mcmods_exporter` version 0.10.2 in the instance's `mods/` directory. The
official launcher had an empty account store. Its vanilla demo entry required
`accessToken`, so standard-profile world entry remains unverified. The real
Fabric and Forge ZIPs for this revision came from singleplayer development
clients. For a standard-profile export, enter a world with an authorized
launcher session and record the resulting ZIP checksum and manifest.

Inspect `status`, `error_count`, capabilities, and each stage before sending
the ZIP to a test project. A cancelled job keeps its staging directory. A ZIP
write failure records `status=failed` in the staging manifest when the
directory remains writable. Retain this evidence, resolve the output path or
disk issue, and start a fresh job. For regression checks keep the previous JAR
and ZIP hash, so the previous loader-matched JAR can be restored while existing
import revisions continue to refer to their original package.

On the first sampled error, the game log identifies a private file under the
game instance's `logs/mcmods-export-*.log`. Its header records the export
archive name, stage and object. Stacks include causes and suppressed exceptions.
Treat these files as private when sharing a ZIP or reporting an issue. Each
job samples one stack per stage, object and exception type, up to 15 ordinary
errors plus a reserved archive failure. Individual stacks have a marked
32,768-character limit. If the file system cannot create an owner-only file,
the game reports that diagnostic logging is unavailable and keeps the manifest
error counts. A successful job with no errors creates no diagnostic file.
The same owner-only rule applies on Windows. On a fresh NTFS instance the
diagnostic has a protected ACL for the runtime account, even when its parent
allows other accounts to read ordinary files. This check ran on
[Windows Server 2025](https://github.com/mcmods-cn/mcmods_exporter/actions/runs/46459018092).
Fatal JVM errors still fail the job when an optional export or cleanup call
would otherwise be handled as a recoverable object error.

To investigate a slow export, reuse the same world, installed mods, resources,
configuration and rendering environment. Inspect the stage `work_steps`,
`max_step_us` and `duration_ms` in the manifest. World-generation registry steps
encode one entry at a time. Resource scans, individual codecs, collection-phase
writes and renders use the client thread. Measure packaging wall time, active
export ticks and full game frames separately.

Registry capture processes one game object per step in the original order.
After capture finishes, subsequent steps write the JSON header, one captured
entry at a time and then the closing delimiters. They use the same Gson
formatting for all values. The client closes the writer before publishing the
complete file through the same-directory replacement used by other stages.
Registry counts are recorded after publication. Cancellation, resource reload,
leaving the world, client shutdown and stage failure release the open writer
and discard its temporary file. An unfinished private file left by a cleanup
error blocks ZIP publication.

OBJ and PNG writes also publish from complete temporary files. A PNG must
reach the actual end chunk before it can replace a texture. A failed write
preserves the previous complete file. If cleanup of the incomplete write
fails, the ZIP is withheld and the files remain in staging for diagnosis.

```sh
./gradlew --no-daemon :common:test \
  --tests '*.RegistryDataStageTest' --tests '*.ExportFilesTest' \
  --tests '*.JsonFilesNullPreservationTest' --tests '*.ExportArchivesTest' \
  --tests '*.ExportPackageTest'
```

On `efcb7c6`, these 17 JUnit tests passed with JDK 17 and no skips. The
registry test compares the bytes from the single-call writer and the
stepped writer, including field order, escaped Unicode, zero and explicit
null. It also checks that partial output stays private and that cancellation
or failure to promote it preserves the previous target. These tests cover the
filesystem boundary. Use the in-game procedure to measure export ticks and the
standard launcher procedure to validate installed release JARs.

When collection ends, the client serializes the manifest and starts one worker
with the staging path, output path and immutable manifest text. The worker
compresses to a hidden file and verifies every entry's content length and CRC.
After checking the original world, connection, resource state and cancellation,
the client publishes the verified ZIP with one hard link. Cleanup then runs on
the worker. Local output needs a filesystem that supports same-directory hard
links. Before publication, cancellation discards the private candidate and keeps
staging. After publication the task remains occupied until cleanup returns.
`finished_at` in the successful ZIP still records the end of stage collection.

In the third-round detached packaging benchmark, both implementations used the
same staged 20 MiB payload across 320 files, JDK 17, one pinned host CPU and seven
measured iterations after two warmups. These are caller and packaging times from
the filesystem workflow without the game renderer.

| ZIP workflow | Longest caller work per run, median / max | Total packaging, median / max |
| --- | ---: | ---: |
| `452941e`, synchronous | 417.381 / 540.813 ms | 417.381 / 540.813 ms |
| `585d02f`, worker and CRC verification | 0.150 / 15.256 ms | 421.904 / 611.635 ms |

The filesystem harness and raw timings are in the round-three handoff. Use the
in-game procedure below to measure client ticks, frames and stage costs.

The language stage indexes the selected resource stacks once and processes
one locale per step. Dependency translations remain available when resolving a
component, and selected namespaces take precedence over dependencies. A single
large locale still needs its JSON decoded and written on the client thread.

For a resource-reload check, confirm the client accepts
`/mcmods_export status` in the active world, start an export, press F3+T and
wait for the game log's `Reloading ResourceManager` event. On `3ad1dd8` the
loader observed the reload during the language stage. The staging manifest
reported `cancelled`, directory format and zero errors after 30 locales, with
no ZIP published. Two earlier automated shortcut attempts completed their
exports without a confirmed reload. Separate runs verified the normal cancel
command and closing the active client window during that stage.

### Measuring export work per tick

In the 0.10.2 validation, two development-only copies timed every active
`ExportJob.tick()` on entry and return. The hook recorded nanoseconds in a
fixed array and wrote it after the final timed call. Both runs used copies of
the same world and resource files, one CPU, Temurin 17, Fabric Loader 0.16.14,
JEI 15.20.0.133, Mesa software rendering, a 1,856 MiB heap and the default
12 ms soft budget. They exported the full `minecraft` namespace, including
145 languages, 2,084 JEI recipes and 8,555 PNGs.

| Source | Active ticks | p50 (ms) | p95 (ms) | p99 (ms) | Maximum (ms) |
| --- | ---: | ---: | ---: | ---: | ---: |
| `b136ed6` | 1,673 | 15.346 | 34.991 | 297.748 | 10,981.182 |
| `3ad1dd8` | 1,763 | 15.365 | 41.465 | 97.869 | 8,149.999 |

The older maximum occurred in the language stage. With one locale per step,
the 146 calls that entered that stage had a 75.519 ms p95 and a 760.838 ms
maximum. The new longest call finished entity rendering, wrote the ZIP and
cleaned the staging directory. Both measurements predate the move of ZIP
finalization to the worker. Whole-job p95 rose in this matched pair on a shared host.

For a repeat measurement, apply the validation handoff's
`tick-benchmark/development-hook.patch` in a disposable checkout and set
`mcmods.export.output` to an empty private directory. After exporting, sort the
`elapsed_ns` column in the sibling `tick-samples.csv` and take the one-based
rank `ceil(percentile × sample_count / 100)`. The handoff retains both raw
files and the input checksums. These times cover active exporter work within
each client tick. Use a separate frame timer for the complete Minecraft frame.
The uninstrumented manifests record a different unit, the longest stage step.
For languages this changed from one 15,863 ms step to 146 steps with a 1,432 ms
maximum in the separate full-package run.

### Resource scheduling comparison

The `resources` stage seeds registered roots in stable order, follows the
dependency queue one resource at a time, and collects the sorted index one
record at a time. The client can check the tick budget between these operations.
Each resource lookup, stream and scan stays on the client thread. Streams are
closed before the next step. The completed index still uses atomic JSON output.
Initial registry sorting, individual pack calls, JSON parsing and final index
serialization can exceed the soft budget.

The 2026-11-23 pair used the same singleplayer world, fixture mod and resource
stack with Minecraft 1.20.1, Fabric Loader 0.16.14 and JEI 15.20.0.133. Both
development runs used one pinned game CPU, software OpenGL, a 1,856 MiB Java
heap and a 12 ms soft budget. Timings describe the shared test host.

| Measurement | `71e548a` | `5d058d3` |
| --- | ---: | ---: |
| Resource work steps | 1 | 15,491 |
| Longest resource step | 1,719.044 ms | 29.544 ms |
| Resource stage elapsed time | 1,719 ms | 4,618 ms |
| Active exporter tick p95 | 57.635 ms | 54.005 ms |
| Full game frame p95 | 96.242 ms | 119.993 ms |
| Packaging elapsed time | 13,979.621 ms | 12,321.471 ms |

The 6,322 exported resource files and `resources/index.json` were identical
byte for byte. The complete archive payload also contains rendering data with
differences between runs. Another `5d058d3` development run measured full game
frame p95 at 95.903 ms. Its capture controller exited 2 after the game completed
because the controller script changed during execution. The frozen rerun is the
`5d058d3` sample in the table.

In a separate `5d058d3` run, a resource reload during copying reached the
cancelled state in 57.757 ms and left 515 files in staging. The final resource
index, published ZIP and temporary ZIP counts were all zero.

To compare revisions, export the same namespace, world, mods and resource stack
from separate checkouts with the same JVM, rendering, language and budget
settings. Preserve both original ZIPs and compare the `resources` stage fields
and `resources/index.json` alongside any game frame samples.

### Matched client traces from 24 November 2026

Two Fabric 1.20.1 development clients used the same 59-file world and input mod, software rendering and the 12 ms soft budget. The baseline was `91b0fafe` and the measured change was `b9104c34`. Their ZIPs contained the same 6,322 resource files and identical resource indexes. The latter ZIP has SHA-256 `b0ade4147adc0f0b25632c6cd99464b31851ca57c29c621bb9e31657b34043b6`. Each raw trace is identified by the producing commit. [Frame, tick, stage and process samples](20261124-client-timings.zip)

| Observation | `91b0fafe` | `b9104c34` |
| --- | ---: | ---: |
| Full game frames, count | 1,848 | 1,881 |
| Full frame P50 / P95 / P99 / max, ms | 36.291 / 145.895 / 586.984 / 2,565.232 | 41.845 / 195.987 / 805.074 / 2,820.482 |
| Active exporter ticks, count | 2,160 | 2,547 |
| Active tick P50 / P95 / P99 / max, ms | 15.028 / 61.220 / 169.194 / 2,223.414 | 15.407 / 68.329 / 215.788 / 2,290.285 |
| ZIP compression / full packaging wall time, s | 10.677 / 11.263 | 17.411 / 17.873 |
| Process peak resident memory, KiB | 2,368,204 | 2,416,304 |

Compute nearest-rank percentiles from the `elapsed_ns` column in each CSV. Tick rows record the stage on entry and on return. A tick can cross stage boundaries. Both jobs completed normally, so their metadata has no cancellation-latency observation. The resource-reload run above measures cancellation separately.

Full-frame P95 rose in this pair. Earlier matched runs recorded 209→273 ms, 193.658→274.288 ms and, in reverse order, 276.187→253.373 ms. Host co-load and cold caches varied. These measurements do not isolate GC, disk contention or GPU time. Use repeated, alternating runs on the target hardware before setting a frame-time budget.

### Checking JEI ingredient placement in game output

Run `./gradlew --no-daemon :common:verifyJeiBackground` on a desktop with
OpenGL 3.2. A hidden window compares two real JEI 20 slot draws against
an empty control using a synthetic renderer and frame. The filled controls
must differ by 256 and 928 pixels. After removing a category display override,
both draws must match their controls exactly. This optional check uses the
Mojmap NeoForge JEI implementation on the test classpath and needs no world.

Use clean 1.21.4 instances with JEI 20.0.0.4 on NeoForge and REI 18.0.815 on Fabric.
Export vanilla crafting and a mod with a tank renderer. Compare the logical
slot rectangles multiplied by the category image scale against the PNG.
Check that the tank frame survives, its fluid disappears and the output stack
can be redrawn from the binding. Check catalysts, alternate ingredients,
component variants, chance labels, and both template-only and excluded types.
For custom layouts (Create, AE2, Farmer's Delight, Botania, or any installed
equivalent), verify at least two recipes per category, including shared
geometry and different drawn extras. Where a matching Mekanism build exists, test the optional bridge on NeoForge with a
non-item chemical and validate its observed amount and ID. A category can
draw directly outside the JEI slot API. Headless tests cannot establish pixel
equivalence for third-party drawing, animation or every scroll position.

Historical geometry reference for 1.20.1 follows.

With Minecraft 1.20.1 and JEI 15.20.0.133, export the `minecraft` namespace
and look up `minecraft:torch` in the crafting recipe collection. Follow that
recipe's `template_id`. The result slot starts at (99, 23) in the 124×62
logical canvas and has size 16×16. The separate background PNG uses 4× scale.

For a custom renderer, use a separate game instance and enable `DebugMode`
in `config/jei/jei-debug.ini` before starting JEI. Export the `jei` namespace.
For a focused run, set `mcmods.export.modules=compatibility,jei` and
`mcmods.export.recipeTypes.exclude=jei:obnoxiously_large_recipe`.
In the upstream `jei:debug` template the fluid input uses 12×47 logical pixels
at (28, 4). Its two fluid outputs use 16×58 at (94, 4) and (114, 4). Each
18×60 tank frame starts one pixel above and to the left of its ingredient.
The frame background and overlay come from JEI's
`assets/jei/textures/jei/gui/debug.png` at texture coordinates (220, 196)
and (238, 196). This exercises offset decorations with the custom sizes and
keeps the upstream zero-amount fluid distinguishable from an empty slot.

## Reusing a recorded game export

When checking a previous producer, pass `--expected-exporter-version` from its
recorded provenance alongside `--export-root`. The default checks the current
build version. Keep the input ZIP and its digest with the validation record.

The backend keeps both loader-specific test mods, their unmodified exports and
the producer commit in `internal/httpapi/testdata/game-20261121/`. Each mod
declares `governancefixture:two_sticks` with one oak plank and two sticks.
Use the matching loader's input JAR to repeat the game run. Keep the original
ZIP for byte-level comparisons. The directory's `provenance.json` pins both
ZIPs and input JARs by SHA256.

The backend repository keeps small, unmodified Minecraft 1.20.1/Fabric 0.16.14/
JEI 15.20.0.133 exports in `internal/httpapi/testdata/audit-20261024/`.
`auditfixture-v7-game-provenance.json` identifies the full sample by producer
commit and SHA256. The producer commit for this sample is
`806214802c1e3447a9895fa5311e73f3be6edfcc`.
Keep the archive unchanged and use a fresh directory to check its contents.
To validate the same bytes with the website importer, run this from the
backend repository:

```sh
go test ./internal/httpapi -run '^(TestExporterSamplePackageContracts|TestExportersForSupportedLoadersMatchRecordedPackages)$' -count=1
```

Set `MCMODS_EXPORT_TEST_DIR` to an isolated directory containing additional
unchanged ZIPs to exercise the same decoder and ownership checks on a new run.

The backend check covers the full and template-only archives and exercises its
decoder, recipe ownership scope, geometry and binding rules in memory. Its
fixture and [provenance](https://github.com/mcmods-cn/mcmods-cn-backend/blob/main/docs/audit-jei-recipe-ownership.md)
describe a historical game run. For changes to game output or thread ownership,
record an export from the new producer commit and its actual loader/JEI matrix.
