# MC百科数据导出器 · Minecraft 1.12.2

此分支提供客户端 **Forge 14.23.5.2860** 构建，使用 Java 8 字节码和 JEI 4.16.1.302 公共 API。导出包沿用 mcmods_exporter 0.10.2 的 [JSON Schema](schema/) 和 ZIP 路径。

将 `mcmods_exporter-forge-1.12.2-0.10.2.jar` 与 JEI 放入实例的 `mods/`。进入单人世界并等待 JEI 完成加载，执行 `/mcmods_export <目标MODID> all`。默认输出目录为 `mcmods-export/`。可用 `/mcmods_export status` 查看进度，用 `/mcmods_export cancel` 取消。使用 HEI 时需要提供相同的 JEI 4 API 和加载器依赖标识。

[安装、参数与导出边界](README.zh-CN.md) · [包格式](docs/export-format-v1.md) · [配方类型过滤](docs/recipe-type-export-policy.md)

## Build and verification

Use a JDK 8 installation for compilation and tests. Gradle 8.8 can run on JDK 8 or JDK 17. With a separate portable JDK 8, set `JAVA8_HOME` to its root. ForgeGradle 6.0.42 applies MCP stable 39 and remaps the release JAR in `build/libs/`.

```powershell
.\gradlew.bat --no-daemon clean test build
python -m pip install -r tools/requirements-contracts.txt
python tools/check_export_contracts.py
python tools/check_classic_export.py
python -m unittest discover -s tools/audit/sys48-contract -p "test_*.py"
```

The JUnit suite writes a synthetic JEI sample to `build/contract-sample/`. The Python checks validate the schemas, the writer output and cross-document references. On a machine with LWJGL 2 pbuffer support, the optional GPU probe tests transparent backgrounds and recovery from interrupted drawing. Add `-PclassicClient` for offline registry, resource, model, advancement and image checks with the mapped Minecraft classes.

```powershell
.\gradlew.bat --no-daemon framebufferProbe -PclassicClient
python tools/check_classic_export.py --offline-zip build/gl-probe/offline.zip
```

Use the ZIP name printed by the task on subsequent runs. The probe uses a disconnected client world and classpath resources. It does not start the Forge mod loader or the JEI runtime. For installed-pack verification, run the client command with the intended pack and check the extracted all-profile ZIP using `python tools/check_export_contracts.py --export-root <directory>`. Check the manifest errors, stage status and `compatibility/capabilities.json` before import.
