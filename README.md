# sgoucomic

在 [ComicShelf for Android v0.5.19](https://github.com/ptkdLLL/comicshelf-android/releases/tag/v0.5.19) 的基础上增加了：

- 全屏阅读与自动隐藏 HUD：进入阅读就绪后自动消除工具栏；支持在设置中开启「阅读时显示页码、时间和电量」（HUD 隐藏后在右下角显示）。
- 横条书架，可切换到封面墙。
- 漫画详情，可查看书目信息和 EH 标签，点标签按分类检索。
- 随机阅读，按当前书库、目录和筛选条件抽取，支持「随机下一本」、「查看同系列」与「查看同作者」。
- S Pen 隔空翻页：单按下一页、双按上一页；在最后一页继续按下一页可自动切换下一本（包括随机模式）。
- 应用屏幕方向、默认阅读方向、数据导入与导出、本机/网关翻译配置与多引擎 OCR 选项。
- 从文件选择器导入 EH 数据包，优先按归档内的 `.ehviewer` GID 匹配。

## 在书架上怎么用

- **直接读，或先看详情**：横条列表里点左侧封面直接阅读，点右侧标题打开「漫画详情」。封面墙里可长按选中一本，再从操作菜单打开详情。导入 EH 数据后，点详情里的标签可按所属分类检索，返回时回到原详情。
- **在当前范围里随机读**：先选书库、目录和筛选条件，再点「随机阅读」。窄屏上从「更多功能」进入。随机打开一本后，可在阅读器底栏点「随机下一本」，继续从同一范围抽取并排除当前这一本；也可直接点「查看同系列」或「查看同作者」快速浏览相关漫画。
- **全屏阅读与状态信息**：进入阅读器时默认隐藏状态栏和导航栏，页面就绪后自动隐藏工具栏（点屏幕中部可随时唤出）。可在「设置 → 阅读」或「阅读设置」中开启「阅读时显示页码、时间和电量」，工具栏隐藏后会在右下角显示当前页码、时间与电量。
- **S Pen 隔空翻页**：支持隔空操作的三星设备启用后，阅读时单按下一页、双按上一页；在最后一页（含连续滚动到底部）继续单按即可自动切换下一本，随机模式下自动抽取随机下一本。

书库可使用本地目录或 SMB/NAS，支持 ZIP/CBZ、RAR/CBR、图片目录、EPUB 和 PDF。局域网 OCR 与整本翻译沿用 ComicShelf 后端，见[部署说明](backend/README.md)。

## 导入 EH 标签与标题（可选）

1. 用 [桌面元数据构建器](ehmeta-builder/README.md) 生成 `ehmeta.db.zip`，或准备可用的同格式数据包。
2. 在「设置 → E-Hentai 数据」点「选择 ZIP 文件并导入」。已放到默认或自定义目录的数据包，也可以用「导入数据包」。
3. 导入后 App 会在本机匹配书库。归档内的 `.ehviewer` GID 优先；没有时依次尝试文件名 GID、标题。已识别 GID 但数据包没有对应记录时，详情会显示缺少元数据。

数据包只包含元数据，不含漫画图片。已有自己的补充记录时，可用[增量合并工具](ehmeta-builder/incremental/README.md)生成新包。

## 从源码构建

本分支提供源码。构建目标为 ARM64、Android 11 及以上；应用 ID 为 `com.comicshelf.app.sgoucomic`，可与原版并存。

已验证的构建环境：JDK 21、Gradle 9.5.x、Android SDK 36、NDK `28.2.13676358`、CMake `3.22.1`。Windows 上还需要能从 `PATH` 找到的原生 Perl（如 Strawberry Perl），用于编译 libaom。

```sh
git clone --branch sgoucomic --single-branch https://github.com/nvidiaowner/comicshelf-android.git
cd comicshelf-android
```

确保 Gradle 能找到 Android SDK；也可在仓库根目录的 `local.properties` 中设置 `sdk.dir`。然后运行：

```sh
gradle :app:assembleSgoucomic
```

默认输出未签名 APK：`app/build/outputs/apk/sgoucomic/app-sgoucomic-unsigned.apk`。安装使用的 APK 需要签名。构建时可用 `-PsgoucomicSigningConfig=<仓库外的 JSON 路径>` 指定自己的配置，字段为 `keystore`（建议填写绝对路径）、`storePass`、`alias`、`keyPass`。密钥及配置请留在仓库外。覆盖安装已有的 sgoucomic 时，须沿用原签名。

运行 Android 单元测试：

```sh
gradle :app:testSgoucomicUnitTest
```

## 上游与许可

- 上游功能、架构和截图见 [ComicShelf README](https://github.com/ptkdLLL/comicshelf-android/blob/v0.5.19/README.md)。Windows 中的局域网翻译服务也可按[一键部署说明](backend/cs-deploy/README.md)配置。
- 本分支沿用 [GPL-3.0](LICENSE)。第三方组件、模型与元数据来源的许可和署名见 [NOTICE](NOTICE)。
- 本项目是阅读与翻译工具，不提供或托管漫画内容。请只使用你有权访问的内容，并遵守其许可。
