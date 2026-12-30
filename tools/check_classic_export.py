"""Validate generated 1.12.2 writer fixtures and optionally an offline GPU probe ZIP.

The JEI sample uses the actual plugin, collectors, selectors and writers with test
wrappers and an injected image. The separate optional client probe uses Minecraft's
renderers and registries. Neither fixture claims a loader or website ingestion test.
"""
import argparse
import json
from pathlib import Path, PurePosixPath
import struct
from zipfile import ZipFile

from jsonschema import Draft202012Validator

from check_export_contracts import ROOT, load, require, validate_jei_collections, validate_capabilities


def validators():
    result = {}
    for path in sorted((ROOT / "schema").rglob("*.schema.json")):
        schema = load(path)
        Draft202012Validator.check_schema(schema)
        result[path.name.split(".")[0]] = Draft202012Validator(schema)
    return result


def png_size(content):
    require(content.startswith(b"\x89PNG\r\n\x1a\n"), "Missing PNG signature")
    require(content[12:16] == b"IHDR" and content[25] == 6, "Expected RGBA PNG")
    return struct.unpack(">II", content[16:24])


def check_jei(folder, schemas):
    manifest = load(folder / "manifest.json")
    schemas["manifest"].validate(manifest)
    require(manifest["loader"] == "forge" and manifest["minecraft_version"] == "1.12.2", "Wrong game")
    require(manifest["exporter_version"] == "0.10.2" and not manifest["error_count"], "Broken fixture")
    index = load(folder / "recipes/jei/categories.json")
    schemas["jei-categories"].validate(index)
    require(index["recipe_count"] == 2 and index["category_count"] == 1, "Missing captured recipes")
    for category in index["categories"]:
        templates = load(folder / category["template_collection"])
        bindings = load(folder / category["recipe_collection"])
        schemas["jei-templates"].validate(templates)
        schemas["jei-recipes"].validate(bindings)
        validate_jei_collections(category, templates, bindings)
        for template in templates["templates"]:
            size = png_size((folder / template["background"]).read_bytes())
            require(size == (category["width"], category["height"]), "Background canvas mismatch")
    print("Passed JEI writer document, binding, geometry and PNG checks")


def check_zip(path, schemas):
    with ZipFile(path) as archive:
        names = set(archive.namelist())
        require(len(names) == len(archive.namelist()) and archive.testzip() is None, "Duplicate or corrupt ZIP member")
        for name in names:
            require(not name.startswith("/") and "\\" not in name and ".." not in PurePosixPath(name).parts,
                    "Unsafe archive path")
        def read(name):
            return json.loads(archive.read(name))
        manifest = read("manifest.json")
        schemas["manifest"].validate(manifest)
        require(manifest["error_count"] == 0 and manifest["status"] == "complete", "Stage errors in probe")
        require(manifest["loader"] == "forge" and manifest["minecraft_version"] == "1.12.2", "Wrong game")
        require(manifest["archive_name"] == path.name, "Mismatched ZIP name")
        validate_capabilities(manifest, read("compatibility/capabilities.json"))
        mapping = {
            "compatibility/capabilities.json": "capabilities",
            "recipes/recipes.json": "recipes",
            "recipes/jei/categories.json": "jei-categories",
            "tags/tags.json": "tags",
            "advancements/advancements.json": "advancements",
            "resources/index.json": "resources",
            "registries/villager_trades.json": "content-associations",
            "registries/machines.json": "content-associations",
            "block_entities/index.json": "block-entity-models",
        }
        for name in sorted(names):
            if not name.endswith(".json"):
                continue
            if name.startswith("registries/"):
                mapping.setdefault(name, "registry")
            elif name.startswith("worldgen/"):
                mapping[name] = "worldgen"
            elif name.endswith(".mesh.json"):
                mapping[name] = "block-entity-models"
            elif name.startswith("entities/models/"):
                model = read(name)
                require(model["obj"] in names and model["vertex_count"] == 4 * model["quad_count"], "Broken OBJ reference")
        for name, schema in mapping.items():
            schemas[schema].validate(read(name))
        for file in read("resources/index.json")["files"] + read("worldgen/data_files.json")["files"]:
            require(archive.getinfo(file["path"]).file_size == file["size_bytes"], "Wrong indexed resource size")
        index = read("recipes/jei/categories.json")
        require(not index["categories"] and not index["recipes"], "Offline probe has no viewer")
        for recipe in read("recipes/recipes.json")["recipes"]:
            require(recipe["serializer"] == "mcmods_exporter:legacy_" + recipe["type"].split(":")[1],
                    "Missing classic recipe adapter")
        for group in ("items", "blocks"):
            data = read(f"registries/{group}.json")
            keys = {entry["id"] for entry in data["entries"]}
            require(len(keys) == data["count"] == len(data["entries"]), "Duplicate variant ID")
            require({"minecraft:wool", *(f"minecraft:wool/__meta/{i}" for i in range(1, 16))} <= keys,
                    "Missing wool metadata")
            if group == "items":
                for recipe in read("recipes/recipes.json")["recipes"]:
                    stacks = [recipe["result"]] + [a for slot in recipe["ingredients"] for a in slot["alternatives"]]
                    require(all("item" not in s or s["item"] in keys for s in stacks), "Unresolved recipe variant")
                for tab in read("registries/creative_tabs.json")["entries"]:
                    require(all(s["item"] in keys for s in tab["items"]), "Unresolved creative tab variant")
            else:
                for machine in read("registries/machines.json")["machines"]:
                    require(all(block["id"] in keys for block in machine["blocks"]), "Unresolved machine block")
                for tile in read("block_entities/index.json")["block_entities"]:
                    require(tile["block_id"] in keys, "Unresolved tile model block")
                    for variant in tile["variants"]:
                        require(variant["obj"] in names and variant["mesh"] in names, "Broken tile model paths")
                        require(all(t["path"] in names for t in variant["textures"]), "Broken tile texture paths")
        for name in names:
            if name.startswith("icons/mob_effects/"):
                size = int(name.split("/")[2])
                require(png_size(archive.read(name)) == (size, size), "Effect image size mismatch")
        print(f"Passed offline client ZIP checks on {len(names)} members and {len(mapping) + 1} schema documents")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline-zip", type=Path)
    options = parser.parse_args()
    schemas = validators()
    print(f"Checked {len(schemas)} JSON schemas")
    check_jei(ROOT / "build/contract-sample", schemas)
    if options.offline_zip:
        check_zip(options.offline_zip, schemas)
