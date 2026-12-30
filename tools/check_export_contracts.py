#!/usr/bin/env python3
"""Validate complete synthetic contract samples, or an unmodified export directory.

The bundled samples exercise the declared wire contract; they are NOT evidence of
Minecraft/JEI execution. --export-root validates actual unpacked game output.
"""
import argparse
import copy
import json
from pathlib import Path
import re
import sys

from jsonschema import Draft202012Validator
from jsonschema.exceptions import ValidationError

ROOT = Path(__file__).resolve().parents[1]
CONTRACTS = {
    "jei-categories-v7": ("jei-categories.schema.json", "RecipeLayoutStage.java", "recipes/jei/categories.json", None),
    "jei-categories-v7-templates-only": ("jei-categories.schema.json", "RecipeLayoutStage.java", None, None),
    "advancements-v2": ("advancements.schema.json", "AdvancementStage.java", "advancements/advancements.json", None),
    "worldgen-data-files-v1": ("worldgen.schema.json", "WorldgenDataStage.java", "worldgen/data_files.json", "files"),
    "natural-generation-v2": ("worldgen.schema.json", "WorldgenDataStage.java", "worldgen/natural_generation.json", "naturalGeneration"),
    "structures-v2": ("worldgen.schema.json", "WorldgenDataStage.java", "worldgen/structures.json", "structures"),
    "languages-v1": ("translations.schema.json", "LanguageStage.java", "translations/languages.json", "index"),
    "language-v1": ("translations.schema.json", "LanguageStage.java", None, "language"),
    "entity-model-v1": ("entity-model.schema.json", "EntityModelStage.java", None, None),
    "loot-tables-v2": ("worldgen.schema.json", "WorldgenDataStage.java", "worldgen/loot_tables.json", "lootTables"),
}


def load(path):
    return json.loads(path.read_text(encoding="utf-8"))


class ContractError(ValueError):
    """A contract mismatch with a diagnostic safe to include in the report."""


def require(condition, message):
    if not condition:
        raise ContractError(message)


def resolve_export_file(root, relative):
    relative = Path(relative)
    path = (root / relative).resolve()
    require(not relative.is_absolute() and path.is_relative_to(root), "Document escapes export root")
    return path


def export_document(root, relative):
    return load(resolve_export_file(root, relative))


def check_ordering(row):
    kind = row.get("layout_kind")
    require(kind in ("shaped", "shapeless", "not_applicable", "unknown"), "Missing or invalid layout kind")
    expected = {"shaped": True, "shapeless": False}.get(kind)
    require("ordered" in row and row["ordered"] is expected, "Missing or inconsistent ordered field")


def check_png(path, dimensions=None):
    with path.open("rb") as stream:
        header = stream.read(24)
        require(header[:16] == bytes.fromhex("89504e470d0a1a0a0000000d49484452"), "Bad PNG header")
        if dimensions:
            size = tuple(int.from_bytes(header[i:i+4], "big") for i in (16, 20))
            require(size == dimensions, "Unexpected template dimensions")
        stream.seek(-12, 2)
        require(stream.read() == bytes.fromhex("0000000049454e44ae426082"), "Incomplete PNG")


def indexed_layouts(index):
    require(index["category_count"] == len(index["categories"]), "Category count mismatch")
    require(index["recipe_count"] == len(index["recipes"]), "Recipe index count mismatch")
    by_type = {category["recipe_type_id"]: {} for category in index["categories"]}
    require(len(by_type) == index["category_count"], "Duplicate recipe type")
    for row in index["recipes"]:
        rows = by_type[row["recipe_type_id"]]
        require(row["recipe_key"] not in rows, "Duplicate recipe key")
        expected = {"shaped": True, "shapeless": False}.get(row["layout_kind"])
        require("ordered" in row and row["ordered"] is expected, "Missing or inconsistent ordered field")
        rows[row["recipe_key"]] = row
    for category in index["categories"]:
        rows = by_type[category["recipe_type_id"]]
        require(len(rows) == category["exported_recipe_count"], "Indexed recipe count mismatch")
        require(category["catalyst_count"] == len(category["catalysts"]), "Catalyst count mismatch")
    require(index["layout_sample_count"] == sum(row["layout_available"] for row in index["recipes"]),
            "Layout count must match available indexed layouts")
    return by_type


def validate_jei_collections(category, templates, recipes, summaries=None):
    """Join the category's two v2 documents using producer IDs, never array positions."""
    for collection in (templates, recipes):
        require(collection["recipe_type_id"] == category["recipe_type_id"], "Collection recipe type disagrees with category")
        require(collection.get("export_mode") == category["export_mode"] and
                collection.get("recipes_omitted") == category["recipes_omitted"], "Collection omission policy disagrees with v7 index")
    require(recipes["template_collection"] == category["template_collection"], "Bindings reference a different template collection")
    require(category["template_count"] == templates["template_count"] == len(templates["templates"]), "Template count mismatch")
    expected = category["exported_recipe_count"]
    if summaries is not None:
        expected = sum(row["layout_available"] for row in summaries.values())
        require(len({row["recipe_key"] for row in recipes["recipes"]}) == expected, "Layout binding key count mismatch")
        for row in recipes["recipes"]:
            summary = summaries[row["recipe_key"]]
            require(summary["layout_available"], "Binding present without a layout")
            for field in ("recipe_id", "recipe_id_source", "recipe_id_canonical", "origin_kind", "source_mod_id",
                          "source_mod_id_source", "source_mod_version", "template_id", "layout_kind", "ordered"):
                require(row[field] == summary[field], "Recipe metadata disagrees with category index")
    require(expected == recipes["count"] == len(recipes["recipes"]), "Exported binding count mismatch")
    require(not category["recipes_omitted"] or not recipes["recipes"], "Template-only category contains recipe bindings")

    slots_by_template = {}
    for template in templates["templates"]:
        template_id = template["template_id"]
        slots = {slot["slot_id"] for slot in template["slots"]}
        require(template_id not in slots_by_template, "Duplicate template ID within category")
        require(template["slot_count"] == len(template["slots"]) == len(slots), "Template slots have inconsistent count or duplicate IDs")
        slots_by_template[template_id] = slots
    for recipe in recipes["recipes"]:
        check_ordering(recipe)
        require(recipe["recipe_type_id"] == category["recipe_type_id"], "Recipe type disagrees with collection")
        slots = slots_by_template.get(recipe["template_id"])
        require(slots is not None, "Recipe references a missing template in its category")
        bindings = {binding["slot_id"] for binding in recipe["bindings"]}
        require(recipe["binding_count"] == len(recipe["bindings"]) == len(bindings), "Bindings have inconsistent count or duplicate IDs")
        require(bindings <= slots, "Recipe refers to an undeclared template slot")


def validate_capabilities(manifest, capabilities):
    for field in ("minecraft_version", "loader"):
        require(manifest[field] == capabilities[field], "Capability environment disagrees with manifest")
    require(capabilities["format_contract"] == manifest["schema_version"], "Capability format disagrees with manifest")
    require(capabilities["profile"] == manifest["configuration"]["profile"], "Capability profile disagrees with manifest")
    ids = [row["id"] for row in capabilities["capabilities"]]
    require(len(ids) == len(set(ids)), "Duplicate capability ID")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--export-root", type=Path, help="Unmodified, unpacked all-profile game export (no synthetic fallback)")
    parser.add_argument("--vanilla-probe", type=Path, help="Output directory from :common:verifyVanillaContracts")
    parser.add_argument("--expected-exporter-version", help="Producer version from the archive's provenance (defaults to the current build)")
    args = parser.parse_args()
    export_root = args.export_root.resolve() if args.export_root else None
    observations = []

    def record(name, operation):
        try:
            operation()
            observations.append({"test": name, "status": "PASS"})
        except ValidationError as error:
            # ValidationError.__str__ includes the entire failed instance. Never
            # print imported documents: diagnostics need only path and rule.
            observations.append({"test": name, "status": "FAIL", "reason": "schema violation", "instance_path": list(error.absolute_path), "schema_path": list(error.absolute_schema_path), "validator": error.validator})
        except ContractError as error:
            observations.append({"test": name, "status": "FAIL", "reason": str(error)})
        except Exception as error:
            observations.append({"test": name, "status": "FAIL", "reason": type(error).__name__})

    def loader_viewer_contracts():
        import tomllib
        fabric = load(ROOT / "fabric/src/main/resources/fabric.mod.json")
        neo = tomllib.loads((ROOT / "neoforge/src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8"))
        dependencies = {d["modId"]: d for d in neo["dependencies"]["mcmods_exporter"]}
        require(dependencies["jei"]["type"] == "required" and dependencies["jei"]["versionRange"] == "[20.0.0.4,)",
                "NeoForge must require the inspected JEI API")
        require(fabric["depends"]["minecraft"] == "1.21.4" and dependencies["minecraft"]["versionRange"] == "[1.21.4,1.21.5)",
                "Binary must target Minecraft 1.21.4")
        require("jei" not in fabric["depends"] and "jei_mod_plugin" not in fabric["entrypoints"]
                and "roughlyenoughitems" in fabric["suggests"], "Fabric must load without the unpublished JEI build")

    record("loaders:viewer-and-minecraft-versions", loader_viewer_contracts)

    def all_writer_versions():
        versions = set()
        for path in (ROOT / "schema").glob("*.schema.json"):
            versions.update(re.findall(r'"const"\s*:\s*"(mcmods-[a-z-]+/v\d+)"', path.read_text(encoding="utf-8")))
        # The localized advancement companion was already a separate v1 writer in 0.10.2.
        versions.add("mcmods-advancements-localized/v1")
        actual = set()
        for path in (ROOT / "common/src/main/java").rglob("*.java"):
            actual.update(re.findall(r'"(mcmods-[a-z-]+/v\d+)"', path.read_text(encoding="utf-8")))
        require(actual == versions, f"Runtime/schema version mismatch: {sorted(actual ^ versions)}")

    record("contract:every-current-writer-version", all_writer_versions)

    for path in sorted((ROOT / "schema").rglob("*.schema.json")):
        record("schema:" + path.name, lambda: Draft202012Validator.check_schema(load(path)))

    for name, (schema_file, source_file, export_file, definition) in CONTRACTS.items():
        schema = load(ROOT / "schema" / schema_file)
        Draft202012Validator.check_schema(schema)
        validator = Draft202012Validator(schema)
        sample = load(ROOT / "schema" / "fixtures" / (name + ".json"))
        expected = (schema["$defs"][definition] if definition else schema)["properties"]["schema_version"]["const"]

        def version_matches_source():
            source = (ROOT / "common/src/main/java/cn/mcmod/wiki/exporter/stage" / source_file).read_text(encoding="utf-8")
            versions = re.findall(r'addProperty\("schema_version",\s*"([^"]+)"\)', source)
            require(expected in versions, f"Schema {expected} has no matching runtime writer; found {versions}")

        record(name + ":runtime-version", version_matches_source)
        record(name + ":complete-synthetic-document", lambda: validator.validate(sample))

        def rejects_old_version():
            invalid = copy.deepcopy(sample)
            invalid["schema_version"] = re.sub(r"/v\d+$", "/v0", invalid["schema_version"])
            require(not validator.is_valid(invalid), "Unrecognized version was accepted")

        record(name + ":reject-unknown-version", rejects_old_version)

        def rejects_previous_version():
            invalid = copy.deepcopy(sample)
            match = re.search(r"/v(\d+)$", invalid["schema_version"])
            invalid["schema_version"] = invalid["schema_version"][:match.start()] + "/v" + str(int(match.group(1)) - 1)
            require(not validator.is_valid(invalid), "Prior major version was silently accepted by current schema")

        record(name + ":reject-prior-major-version", rejects_previous_version)

        def rejects_missing_required():
            invalid = copy.deepcopy(sample)
            del invalid["schema_version"]
            require(not validator.is_valid(invalid), "Missing required version was accepted")

        record(name + ":reject-missing-required", rejects_missing_required)
        if export_root and export_file:
            record(name + ":actual-game-document", lambda: validator.validate(export_document(export_root, export_file)))

    # v7 introduces omission semantics. A templates-only category must never
    # pretend its samples are exported recipes; full mode retains recipes.
    schema = load(ROOT / "schema/jei-categories.schema.json")
    validator = Draft202012Validator(schema)
    sample = load(ROOT / "schema/fixtures/jei-categories-v7-templates-only.json")

    def rejects_inconsistent_omission():
        invalid = copy.deepcopy(sample)
        invalid["categories"][0]["recipes_omitted"] = False
        require(not validator.is_valid(invalid), "templates_only without recipes_omitted was accepted")

    record("jei-v7:reject-inconsistent-omission", rejects_inconsistent_omission)

    def rejects_wrong_nested_type():
        invalid = copy.deepcopy(load(ROOT / "schema/fixtures/natural-generation-v2.json"))
        invalid["entries"][0]["outputs"] = "not-an-array"
        require(not Draft202012Validator(load(ROOT / "schema/worldgen.schema.json")).is_valid(invalid), "Invalid nested outputs accepted")

    record("natural-generation-v2:reject-wrong-nested-type", rejects_wrong_nested_type)

    def checks_worldgen_data_file_source():
        validator = Draft202012Validator(load(ROOT / "schema/worldgen.schema.json"))
        document = load(ROOT / "schema/fixtures/worldgen-data-files-v1.json")
        item = document["files"][0]
        require(item["source_mod_id"] != item["object_id"].split(":", 1)[0], "Fixture must cover a namespace override")
        validator.validate(document)
        item["source_mod_id"] = 1
        require(not validator.is_valid(document), "Non-string source mod ID was accepted")
        del item["source_mod_id"]
        validator.validate(document)

    record("worldgen-data-files-v1:source-mod-id-and-prior-v1-compatibility", checks_worldgen_data_file_source)

    def checks_advancement_rewards():
        validator = Draft202012Validator(load(ROOT / "schema/advancements.schema.json"))
        document = load(ROOT / "schema/fixtures/advancements-v2.json")
        entry = document["advancements"][0]
        entry["rewards"] = None
        validator.validate(document)
        entry["rewards"] = {"experience": 0}
        validator.validate(document)
        for invalid in (False, 0, "none", []):
            entry["rewards"] = invalid
            require(not validator.is_valid(document), "Invalid advancement reward type was accepted")
        del entry["rewards"]
        require(not validator.is_valid(document), "Missing advancement rewards field was accepted")

    record("advancements-v2:empty-rewards-and-required-type", checks_advancement_rewards)

    record("jei-v6:explicit-legacy-contract", lambda: Draft202012Validator(
        load(ROOT / "schema/legacy/jei-categories-v6.schema.json")
    ).validate(load(ROOT / "schema/fixtures/jei-categories-v6.json")))
    template_schema = Draft202012Validator(load(ROOT / "schema/jei-templates.schema.json"))
    recipe_schema = Draft202012Validator(load(ROOT / "schema/jei-recipes.schema.json"))
    template = load(ROOT / "schema/fixtures/jei-templates-v2.json")
    recipes = load(ROOT / "schema/fixtures/jei-recipes-v2.json")
    record("jei-v2:complete-template-distinct-hit-and-visual-rect", lambda: template_schema.validate(template))
    record("jei-v2:complete-bindings-empty-slot-and-unknown-chance", lambda: recipe_schema.validate(recipes))

    def check_observed_quantities():
        sample = copy.deepcopy(recipes)
        binding = sample["recipes"][0]["bindings"][1]
        binding["alternatives"] = [
            {"type": "fluid_stack", "resource_location": "example:fluid"},
            {"type": "fluid_stack", "resource_location": "example:empty", "amount": 0},
        ]
        recipe_schema.validate(sample)
        for invalid in (-1, None, "0"):
            binding["alternatives"][1]["amount"] = invalid
            require(not recipe_schema.is_valid(sample), "An unrepresentable helper quantity was accepted")

    record("jei-v7:absent-and-zero-candidate-quantities", check_observed_quantities)

    def rejects_bad_rect():
        invalid = copy.deepcopy(template)
        invalid["templates"][0]["slots"][0]["rect"]["width"] = -1
        require(not template_schema.is_valid(invalid), "Negative hit rectangle width was accepted")

    record("jei-v2:reject-bad-template-rect", rejects_bad_rect)

    def rejects_bad_probability():
        invalid = copy.deepcopy(recipes)
        invalid["recipes"][0]["bindings"][1].update(chance_available=True, chance=1.5)
        require(not recipe_schema.is_valid(invalid), "Out-of-range probability was accepted")

    record("jei-v2:reject-bad-probability", rejects_bad_probability)

    def rejects_fractional_count():
        invalid = copy.deepcopy(recipes)
        invalid["recipes"][0]["bindings"][1]["alternatives"][0]["count"] = 0.5
        require(not recipe_schema.is_valid(invalid), "Fractional item count was accepted")

    record("jei-v2:reject-fractional-item-count", rejects_fractional_count)

    category = load(ROOT / "schema/fixtures/jei-categories-v7.json")["categories"][0]
    record("jei-v7:category-to-template-to-bindings", lambda: validate_jei_collections(
        category, template, recipes, indexed_layouts(load(ROOT / "schema/fixtures/jei-categories-v7.json"))[category["recipe_type_id"]]))
    record("jei-v7:templates-only-count", lambda: indexed_layouts(
        load(ROOT / "schema/fixtures/jei-categories-v7-templates-only.json")))

    def rejects_dangling_slot():
        invalid = copy.deepcopy(recipes)
        invalid["recipes"][0]["bindings"][0]["slot_id"] = "input_99"
        recipe_schema.validate(invalid)
        try:
            validate_jei_collections(category, template, invalid)
        except ContractError:
            return
        raise ContractError("A binding to an undeclared slot was accepted")

    record("jei-v7:reject-undeclared-slot", rejects_dangling_slot)

    registry_schema = Draft202012Validator(load(ROOT / "schema/registry.schema.json"))
    for registry, valid, invalid in (
        ("mods", "minecraft", "minecraft:stone"),
        ("key_mappings", "key.example.open_menu", ""),
        ("items", "minecraft:stone", "stone"),
    ):
        def check_registry_id(registry=registry, valid=valid, invalid=invalid):
            row = {"id": valid}
            document = {"schema_version": "mcmods-registry/v1", "registry": registry, "count": 1, "entries": [row]}
            registry_schema.validate(document)
            row["id"] = invalid
            require(not registry_schema.is_valid(document), "Invalid ID for this registry was accepted")

        record(f"registry:{registry}-identity", check_registry_id)

    manifest_schema = Draft202012Validator(load(ROOT / "schema/manifest.schema.json"))
    failed_manifest = load(ROOT / "schema/fixtures/manifest-package-failed-v1.json")
    record("manifest:failed-staging-directory", lambda: manifest_schema.validate(failed_manifest))
    record("manifest:reject-failed-zip", lambda: require(
        not manifest_schema.is_valid(dict(failed_manifest, package_format="zip")),
        "A failed staging manifest was accepted as a ZIP"
    ))

    def component_and_ordering():
        stack = {"item": "example:tool", "count": 1, "components": '{"minecraft:damage":7}'}
        recipe = {"id": "example:tool", "source_mod_id": "example", "source_mod_version": "1",
                  "source_mod_id_source": "recipe_id_namespace", "type": "example:press",
                  "serializer": "example:press", "layout_classification_source": "recipe_type",
                  "ingredients": [{"alternatives": [stack], "alternative_count": 1}],
                  "result": stack, "layout_kind": "unknown", "ordered": None}
        sample = {"schema_version": "mcmods-recipes/v2", "count": 1, "recipes": [recipe]}
        validator = Draft202012Validator(load(ROOT / "schema/recipes.schema.json"))
        validator.validate(sample)
        for field in ("serializer", "layout_classification_source", "layout_kind", "ordered"):
            value = recipe.pop(field)
            require(not validator.is_valid(sample), "Missing base recipe field accepted: " + field)
            recipe[field] = value
        recipe.update(layout_kind="shaped", ordered=True)
        require(not validator.is_valid(sample), "Shaped recipe with no grid accepted")
        recipe.update(layout_kind="unknown", ordered=None)
        stack["components"] = False
        require(not validator.is_valid(sample), "Invalid component patch type accepted")
        for kind, expected in (("shaped", True), ("shapeless", False), ("unknown", None), ("not_applicable", None)):
            check_ordering({"layout_kind": kind, "ordered": expected})
            try:
                check_ordering({"layout_kind": kind})
            except ContractError:
                continue
            raise ContractError("Missing ordered field accepted")

    record("recipes:component-patch-and-explicit-ordering", component_and_ordering)

    if args.vanilla_probe:
        probe = args.vanilla_probe.resolve()

        def check_probe(filename, schema, records, count):
            document = export_document(probe, filename)
            Draft202012Validator(load(ROOT / "schema" / (schema + ".schema.json"))).validate(document)
            rows = document[records]
            require(len(rows) == document[count] > 1000, "Incomplete vanilla probe output")
            require(len({row["id"] for row in rows}) == len(rows), "Duplicate vanilla probe ID")
            if schema == "recipes":
                for row in rows:
                    check_ordering(row)
                    require(row["serializer"] == row["recipe_data"]["type"], "Serializer mismatch")
            if schema == "resources":
                for row in rows:
                    path = resolve_export_file(probe, row["path"])
                    require(path.stat().st_size == row["size_bytes"], "Missing or incomplete asset")

        for filename, schema, records, count in (
            ("items.json", "registry", "entries", "count"),
            ("recipes.json", "recipes", "recipes", "count"),
            ("resources/index.json", "resources", "files", "asset_count"),
        ):
            record("vanilla-probe:" + filename, lambda: check_probe(filename, schema, records, count))

    if export_root:
        def check_index(relative, schema):
            document = export_document(export_root, relative)
            Draft202012Validator(load(ROOT / "schema" / (schema + ".schema.json"))).validate(document)
            return document

        for relative, schema in (
            ("tags/tags.json", "tags"),
            ("resources/index.json", "resources"), ("block_entities/index.json", "block-entity-models"),
            ("registries/machines.json", "content-associations"),
            ("registries/villager_trades.json", "content-associations"),
            *((f"worldgen/{name}.json", "worldgen") for name in ("registries", "dimensions", "biomes", "entity_spawns")),
        ):
            record("actual:" + relative, lambda: check_index(relative, schema))

        def actual_ingredients():
            path = "ingredients/ingredients.json"
            if resolve_export_file(export_root, path).exists():
                check_index(path, "ingredients")
                return
            capabilities = export_document(export_root, "compatibility/capabilities.json")
            index = export_document(export_root, "recipes/jei/categories.json")
            require(capabilities["loader"] == "fabric" and any(
                cap["id"] == "jei_layouts" and cap["status"] == "unavailable" and cap["source"] == "no_recipe_viewer"
                for cap in capabilities["capabilities"]
            ) and not index["categories"] and not index["recipes"],
                "Missing ingredients require an explicitly unavailable Fabric viewer and empty recipe index")

        record("actual:ingredients/ingredients.json", actual_ingredients)

        def actual_recipes():
            document = check_index("recipes/recipes.json", "recipes")
            require(document["count"] == len(document["recipes"]), "Recipe count mismatch")
            for recipe in document["recipes"]:
                check_ordering(recipe)

        def actual_languages():
            index = check_index("translations/languages.json", "translations")
            require(index["count"] == len(index["languages"]), "Language count mismatch")
            for row in index["languages"]:
                locale = row["locale"]
                language = check_index(f"translations/{locale}.json", "translations")
                require(language["locale"] == locale, "Language identity mismatch")
                require(row["translation_count"] == language["translation_count"] == len(language["translations"]),
                        "Translation count mismatch")

        def actual_assets():
            for path in (export_root / "entities/models").rglob("*.json"):
                model = check_index(path.relative_to(export_root), "entity-model")
                require(resolve_export_file(export_root, model["obj"]).is_file(), "Missing entity OBJ")
            for path in (export_root / "block_entities/models").rglob("*.mesh.json"):
                check_index(path.relative_to(export_root), "block-entity-models")
            for directory in ("icons", "entities/renders", "ingredients"):
                for path in (export_root / directory).rglob("*.png"):
                    check_png(resolve_export_file(export_root, path.relative_to(export_root)))

        record("actual:registered-recipes", actual_recipes)
        record("actual:translations", actual_languages)
        record("actual:models-and-rendered-pngs", actual_assets)

        def validate_actual_collections():
            categories = export_document(export_root, "recipes/jei/categories.json")
            summaries = indexed_layouts(categories)
            for summary in categories["recipes"]:
                check_ordering(summary)
            for category in categories["categories"]:
                require(category["catalyst_count"] == len(category["catalysts"]), "Catalyst count mismatch")
                templates = export_document(export_root, category["template_collection"])
                bindings = export_document(export_root, category["recipe_collection"])
                template_schema.validate(templates)
                recipe_schema.validate(bindings)
                validate_jei_collections(category, templates, bindings, summaries[category["recipe_type_id"]])
                size = tuple(templates["canvas"][axis] * templates["image_scale"] for axis in ("width", "height"))
                for template in templates["templates"]:
                    check_png(resolve_export_file(export_root, template["background"]), size)

        record("jei:actual-game-referenced-template-and-binding-collections", validate_actual_collections)
        record("manifest:actual-game-schema", lambda: Draft202012Validator(
            load(ROOT / "schema/manifest.schema.json")
        ).validate(export_document(export_root, "manifest.json")))

        def actual_registry_identities():
            for name in ("mods", "key_mappings", "items", "blocks", "entity_types", "mob_effects", "fluids",
                         "enchantments", "creative_tabs", "block_entity_types", "menu_types"):
                document = export_document(export_root, f"registries/{name}.json")
                registry_schema.validate(document)
                require(document["registry"] == name, "Registry identity disagrees with its filename")
                require(document["count"] == len(document["entries"]), "Registry entry count mismatch")

        record("registry:actual-game-mod-key-and-item-identities", actual_registry_identities)

        def actual_capabilities():
            manifest = export_document(export_root, "manifest.json")
            capabilities = export_document(export_root, "compatibility/capabilities.json")
            Draft202012Validator(load(ROOT / "schema/capabilities.schema.json")).validate(capabilities)
            validate_capabilities(manifest, capabilities)

        record("capabilities:actual-game-schema-and-environment", actual_capabilities)

        def actual_complete_supported_export():
            manifest = export_document(export_root, "manifest.json")
            require(manifest["minecraft_version"] == "1.21.4", "Sample requires this repository's supported Minecraft version")
            require(manifest["loader"] in ["fabric", "neoforge"], "Sample requires a currently supported loader")
            require(manifest["status"] == "complete" and manifest["error_count"] == 0, "Game export is incomplete or contains exporter errors; inspect original game evidence")
            require(manifest["configuration"]["profile"] == "all", "Full contract validation requires the all profile")
            require(not manifest["errors"] and manifest["stages"] and all(stage["status"] == "complete" for stage in manifest["stages"]),
                    "Manifest contains errors or unfinished stages")
            build_version = next(line.split("=", 1)[1].strip() for line in (ROOT / "gradle.properties").read_text(encoding="utf-8").splitlines() if line.startswith("mod_version="))
            expected_version = args.expected_exporter_version or build_version
            require(manifest["exporter_version"] == expected_version, "Manifest exporter version differs from the expected producer version")

        record("manifest:actual-game-complete-supported-all-profile", actual_complete_supported_export)
    print(json.dumps({"sample_kind": "actual-game-and-synthetic" if args.export_root else "vanilla-probe-and-synthetic" if args.vanilla_probe else "synthetic-contract-only", "results": observations}, ensure_ascii=False, indent=2))
    return int(any(row["status"] != "PASS" for row in observations))


if __name__ == "__main__":
    sys.exit(main())
