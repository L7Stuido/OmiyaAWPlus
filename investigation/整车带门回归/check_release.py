"""Verify the installed AW binary API and the contents of the assembled SS43 jar."""
import argparse
import io
import json
from pathlib import Path
import subprocess
import tomllib
from zipfile import ZipFile


def visible_api(javap, jar, names):
    if not names:
        return {}
    result = subprocess.run([str(javap), "-J-Dfile.encoding=UTF-8", "-protected", "-s",
                             "-classpath", str(jar), *names], check=True, capture_output=True)
    output = result.stdout.decode("utf-8", errors="replace")
    classes = {}
    current = None
    method = None
    for line in output.splitlines():
        text = line.strip()
        if not line.startswith(" ") and text.endswith("{"):
            head = text.split("<", 1)[0].split()
            name = next((word for word in head if word in names), None)
            current = classes.setdefault(name, set())
        elif current is not None and text.startswith(("protected ", "public ")):
            head = text.split("(", 1)[0].rstrip(";").split()
            method = (head[-1], "static" in head, "public" in head)
        elif current is not None and text.startswith("descriptor:") and method:
            current.add((*method, text.split(":", 1)[1].strip()))
            method = None
        elif text == "}":
            current = None
    if set(classes) != set(names):
        raise ValueError(f"unparsed javap classes: {set(names) ^ set(classes)}")
    return classes


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("release", type=Path)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("--jdk", type=Path, default=Path("C:/JDK21"))
    args = parser.parse_args()
    with ZipFile(args.release) as release, ZipFile(args.baseline) as old:
        assert release.testzip() is None
        assert len(release.namelist()) == len(set(release.namelist()))
        removed = [name for name in old.namelist() if name.endswith(".class") and name not in release.namelist()]
        assert not removed, removed
        changed = sorted(n[:-6].replace("/", ".") for n in old.namelist() if n.endswith(".class")
                         and release.getinfo(n).CRC != old.getinfo(n).CRC)
        # javap reports each class by binary name including nested classes.
        javap = args.jdk / "bin/javap"
        previous = visible_api(javap, args.baseline, changed)
        current = visible_api(javap, args.release, changed)
        for name in changed:
            missing = previous[name] - current[name]
            assert not missing, (name, missing)
        print(f"AW compatibility: {len(changed)} replaced classes retain previous public/protected signatures.")
        meta = json.loads(release.read("META-INF/jarjar/metadata.json"))
        modules = {}
        for entry in meta["jars"]:
            with ZipFile(io.BytesIO(release.read(entry["path"]))) as module:
                assert module.testzip() is None
                if entry["identifier"]["group"] != "jp.omiyalab":
                    continue
                info = tomllib.loads(module.read("META-INF/neoforge.mods.toml").decode())
                mod = info["mods"][0]
                assert entry["version"]["artifactVersion"] == mod["version"]
                for mixin in info.get("mixins", []):
                    config = json.loads(module.read(mixin["config"]))
                    for category in ("mixins", "client", "server"):
                        for target in config.get(category, []):
                            assert (config["package"] + "." + target).replace(".", "/") + ".class" in module.namelist()
                modules[mod["modId"]] = mod["version"]
        assert set(modules) == {"omiyadoors", "omiya_train_lighting"}, modules
        print("CRC, nested mod versions and all declared mixin classes OK:", modules)


if __name__ == "__main__":
    main()
