"""Compare Blockbench imports using the SS43 profile and this project's mapped game jar."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MODELS = ("临港DZ38_S2D-005_总装_四轮整合.bbmodel", "189sASAMA-MT全车壳无门.bbmodel")


def run_java(exe, args, work):
    result = subprocess.run([str(exe), *map(str, args)], cwd=work, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT)
    output = result.stdout.decode("utf-8", errors="replace")
    if result.returncode:
        raise RuntimeError(output)
    return output


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--instance", type=Path, default=Path("C:/Minecraft/.minecraft/versions/1.21.1SS43"))
    parser.add_argument("--jdk", type=Path, default=Path("C:/JDK21"))
    parser.add_argument("--baseline", type=Path, help="Known pre-feature AW jar (default: the SS43 0.3.23 jar or its installation backup)")
    parser.add_argument("--assets-only", action="store_true", help="Exercise model transfer and library colors on the candidate")
    parser.add_argument("--candidate", type=Path, help="Exercise an assembled AW distribution and its nested Doors and lighting jars")
    parser.add_argument("--mapped-game", type=Path, help="Minecraft 1.21.1 mapped vanilla jar from Loom")
    args = parser.parse_args()
    instance = args.instance.resolve()
    profile = json.loads((instance / (instance.name + ".json")).read_text(encoding="utf-8-sig"))
    libraries = instance.parents[1] / "libraries"
    version_args = profile["arguments"]["game"]
    neo = version_args[version_args.index("--fml.neoForgeVersion") + 1]
    dependencies = [libraries / "net/neoforged/neoforge" / neo / f"neoforge-{neo}-universal.jar"]
    if args.mapped_game:
        mapped = args.mapped_game
    else:
        maven = ROOT / "grok-version/.gradle/loom-cache/minecraftMaven/net/minecraft"
        artifact = "minecraft-merged-faf33ba1ca"
        mapping = "1.21.1-loom.mappings.1_21_1.layered+hash.40545-v2"
        mapped = maven / artifact / mapping / f"{artifact}-{mapping}.jar"
    dependencies.insert(0, mapped)
    pack_jar, = (instance / "mods").glob("ShanhaiiOmiyaDashpanels-*.jar")
    dependencies.append(pack_jar)
    mods = instance / "mods"
    sable, = mods.glob("sable-neoforge-*.jar")
    create, = mods.glob("create-1.21.1-*.jar")
    for pattern in ("sable-photomancy-*.jar", "drivebysable-*.jar"):
        module, = mods.glob(pattern)
        dependencies.append(module)
    dependencies.extend((sable, create))
    for library in profile["libraries"]:
        path = library.get("downloads", {}).get("artifact", {}).get("path")
        if path and (libraries / path).is_file():
            dependencies.append(libraries / path)
    candidate = args.candidate or ROOT / "train-lighting/build/workshop/armourersworkshop-astrabeta11-patched.jar"
    baseline = args.baseline
    if baseline is None:
        old_name = "armourersworkshop-1.21.1-astra11-doors-lighting-0.3.23.jar"
        installed = instance / "mods" / old_name
        backup = instance / "omiya-update-backups/doors-0.3.23-before-integrated-0.3.24" / old_name
        baseline = installed if installed.is_file() else backup
    models = [instance / "armourers_workshop/model-imports" / name for name in MODELS]
    inputs = [candidate, baseline, *dependencies[:2], *models]
    for file in inputs:
        if not file.is_file():
            raise FileNotFoundError(file)
    with tempfile.TemporaryDirectory(prefix="aw-door-check-") as directory:
        work = Path(directory)
        for parent in (sable, create):
            with ZipFile(parent) as archive:
                for name in archive.namelist():
                    if name.startswith("META-INF/jarjar/") and name.endswith(".jar"):
                        module = work / Path(name).name
                        module.write_bytes(archive.read(name))
                        dependencies.append(module)

        def classpath(jar):
            # ASCII file URIs keep long paths and non-ASCII names portable on Windows.
            modules = []
            with ZipFile(jar) as archive:
                for name in archive.namelist():
                    if name.startswith(("META-INF/jarjar/omiyadoors-", "META-INF/jarjar/omiya-train-lighting-")) and name.endswith(".jar"):
                        module = work / Path(name).name
                        module.write_bytes(archive.read(name))
                        modules.append(module)
            if not modules:
                modules = [ROOT / "train-lighting/build/classes/java/main", ROOT / "train-lighting/doors/build/classes/java/main"]
            entries = [work.as_uri() + "/", *(p.resolve().as_uri() + ("/" if p.is_dir() else "") for p in (jar, *modules, *dependencies))]
            value = "Class-Path: " + " ".join(entries)
            lines = [value[:68], *(" " + value[i:i+67] for i in range(68, len(value), 67))]
            manifest = "\r\n".join(["Manifest-Version: 1.0", *lines, "", ""])
            out = work / "classpath.jar"
            with ZipFile(out, "w") as archive:
                archive.writestr("META-INF/MANIFEST.MF", manifest)
            return out
        if args.assets_only:
            cp = classpath(candidate)
            run_java(args.jdk / "bin/javac", ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", work,
                     HERE / "ModelTransferCheck.java", HERE / "LibraryColorCheck.java"], work)
            print(run_java(args.jdk / "bin/java", ["-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", cp,
                     "moe.plushie.armourers_workshop.omiya.transfer.ModelTransferCheck", models[0]], work))
            return
        run_java(args.jdk / "bin/javac", ["-encoding", "UTF-8", "-proc:none", "-cp", classpath(candidate),
                                          "-d", work, HERE / "DoorImportCheck.java", HERE / "DoorPackCheck.java", HERE / "DoorBlueprintCheck.java",
                                          HERE / "VehicleWorldCheck.java", HERE / "VehicleShadowCheck.java",
                                          HERE / "BuilderDoorCheck.java"], work)
        hashes = {}
        for mode, jar in (("candidate", candidate), ("installed", baseline)):
            output = run_java(args.jdk / "bin/java", ["-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                              "-cp", classpath(jar), "DoorImportCheck", mode, *models], work)
            for line in output.splitlines():
                if any(key in line for key in ("Exporter class:", "import path=", "nodeIds=", "validated tracks=", "normalized sha256=", "vehicle pack", "world door", "ordinary blueprint", "builder door preview")):
                    print(line)
            hashes[mode] = re.findall(r"normalized sha256=([0-9a-f]{64})", output)
        if len(hashes["candidate"]) != 2 * len(models) or hashes["candidate"] != hashes["installed"]:
            raise RuntimeError(f"Serialized skin comparison failed: {hashes}")


if __name__ == "__main__":
    main()
