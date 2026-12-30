# FloatSolve · 悬浮搜题

在任意可截屏的应用中，通过悬浮球截屏或拍照。先看预览，再决定是否把图片和问题发给自己配置的视觉模型。

[下载 Android 安装包](https://github.com/hood-git/floatsolve/releases/latest) · 支持 Android 8.0 及以上

<p>
  <img src="docs/home.png" alt="首页和悬浮球手势" width="30%">
  <img src="docs/drawer.png" alt="左侧菜单" width="30%">
  <img src="docs/settings.png" alt="应用设置" width="30%">
</p>

## 使用

1. 点首页「解题模型」，选择 OpenAI 兼容或 Anthropic 接口，填写地址、密钥和视觉模型名称。可展开「高级设置」调整输出长度和提示词。测试连接仅发送文字。
2. 点「开启悬浮窗」，按系统提示允许悬浮窗和屏幕捕获。
3. 单击悬浮球截屏，双击拍照，拖动调整位置，长按 3 秒关闭。预览后输入问题并发送，可复制回答或继续追问。

模型配置保存在应用私有存储中。请只使用可信的模型接口，优先选择 HTTPS。发送前请确认截图中没有不希望分享的内容。模型调用可能产生费用。

## 应用内更新

在首页点左上角或从左侧向右滑动。侧边栏右下角的「检查更新」会查询最新正式版，有新版时直接下载并校验，最后打开 Android 安装确认。首次安装可能需要允许此应用安装软件，授权后返回应用即可继续。

左下角齿轮可调整「启动时检查更新」和 GitHub 更新来源。启动检查默认开启，发现新版时先询问是否下载。旧版已保存的自定义仓库会保留，可在「更新来源」中恢复默认。默认来源为 `hood-git/floatsolve`，设备需要能连接 GitHub API 和 Release 下载服务。

## 构建和发布

在 Windows 上使用 PowerShell 7、JDK 17 或 21 以及 Android SDK。项目使用 Android 原生 Java，直接通过 aapt2、javac、D8 和 apksigner 构建。验证环境使用 Android SDK Platform 36.1 和 Build Tools 37.0.0。

- 配置 `ANDROID_HOME` 和 `JAVA_HOME`，也可使用脚本自动识别的标准安装路径。
- 在本地设置 `FLOATSOLVE_KEYSTORE`（密钥库路径）、`FLOATSOLVE_STORE_PASS` 和可选的 `FLOATSOLVE_KEY_PASS`，密钥别名为 `floatsolve`。覆盖安装必须沿用原签名。请在仓库外备份密钥，不要提交凭据。
- 运行 `./build-apk.ps1`，产物位于 `dist/`。如需指定版本，可运行 `./build-apk.ps1 -VersionName 1.2.0 -VersionCode 3`。版本名称和版本号必须同时递增。
- 发布时将对应源代码推送到 GitHub，用形如 `v1.2.0` 的标签创建正式 Release，并上传对应的 `floatsolve-1.2.0.apk`。仅推送代码或发布预览版不会触发更新。

更新程序会比对下载大小、GitHub 提供的 SHA-256（如有）、包名、签名、版本名和版本号。自行构建并分发的版本应使用自己的签名和更新仓库。
