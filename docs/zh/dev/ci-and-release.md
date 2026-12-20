# CI/CD 与版本发布指南

仓库已内置完整的 **GitHub Actions** 自动化工作流，涵盖持续集成校验、版本自动打包发布以及 GitHub Pages 文档站自动部署。

## 工作流一览

| 工作流文件 | 触发条件 | 核心职责 |
| --- | --- | --- |
| `.github/workflows/ci.yml` | 推送或提交 PR 到 `main` / `master` / `next`，或手动触发 | 运行 `:userscript` 与 `:app` 单元测试、Android Lint、编译 Debug APK & UserScript JAR 并上传构建产物，同时校验文档站构建。 |
| `.github/workflows/release.yml` | 推送 `v*` 标签（如 `v2.1.0`），或手动触发 `workflow_dispatch` | 三段式隔离发布：`build`（单测 + 编译未签名 APK & `:userscript` JAR）→ `sign`（调用组织统一签名工作流 `zmide/.github` 执行 16KB 对齐、`apksigner` 签名与验签）→ `publish`（汇总 `SHA256SUMS.txt` 并创建 GitHub Release）。 |
| `.github/workflows/docs.yml` | `docs/**` 或工作流文件更新并推送到 `main` / `master` / `next`，或手动触发 | 使用 pnpm + VitePress 构建静态文档站并直接部署到 GitHub Pages。 |

---

## 配置 Android 正式签名 Secrets

`release.yml` 已接入 `zmide` 组织级可复用签名工作流 [`zmide/.github/.github/workflows/sign-android.yml@v1`](https://github.com/zmide/.github/blob/main/docs/android-signing.md)，将 **编译（`build`）**、**签名（`sign`）** 与 **发布（`publish`）** 拆分为三个权限隔离的 Job，构建阶段不会接触签名私钥。

默认通过 `secrets: inherit` 继承 **`zmide` Organization Secrets**，如需为本仓库使用独立签名证书，可在仓库自身的 **Settings -> Secrets and variables -> Actions -> Repository secrets** 中配置以下同名 4 项（GitHub Actions 会自动优先使用仓库级 Secrets 覆盖组织级配置）：

| Secret 名称 | 必填 | 说明 |
| --- | --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 是 | 签名证书文件（`.jks` 或 `.keystore`）的 Base64 编码字符串 |
| `ANDROID_KEYSTORE_PASSWORD` | 是 | Keystore 密码 |
| `ANDROID_KEY_ALIAS` | 是 | 签名密钥别名（Alias） |
| `ANDROID_KEY_PASSWORD` | 否 | 密钥密码（留空时自动回退为 `ANDROID_KEYSTORE_PASSWORD`） |

### 生成 Keystore 并导出 Base64

如果你还没有发布证书，可使用 JDK 自带的 `keytool` 生成（请妥善离线备份，**切勿提交到 Git 仓库**）：

```bash
keytool -genkeypair -v \
  -keystore release.keystore \
  -storetype PKCS12 \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -alias holeconsole
```

将证书转换为单行 Base64 字符串后粘贴到 `ANDROID_KEYSTORE_BASE64`：

```bash
# macOS
base64 -i release.keystore | tr -d '\n'

# Linux
base64 -w 0 release.keystore
```

::: info 未配置签名 Secrets 时的降级机制
即使组织与仓库均尚未配置上述 Secrets，`release.yml` 仍可正常运行：签名阶段会自动降级，最终发布可直接安装的 `HoleConsole-vX.Y.Z-debug.apk` 与 `HoleConsole-vX.Y.Z-release-unsigned.apk`，并在 Release 说明中给出明确提示。正式签名时 Release 说明会自动附带签名证书 SHA-256 指纹供核验。
:::

---

## 发布新版本

### 方式一：推送 Git Tag（推荐）

```bash
git tag v2.1.0
git push origin v2.1.0
```

- 稳定版本标签示例：`v2.1.0`
- 预发布版本标签示例：`v2.1.0-beta.1`、`v2.1.0-rc.1`（工作流会自动识别 `-` 后缀并标记为 **Pre-release**）
- 工作流会自动将语义化版本号映射为单调递增的 Android `versionCode`（例如 `2.1.0-beta.1` < `2.1.0-rc.1` < `2.1.0`），确保 Android 覆盖升级平滑无冲突。

### 方式二：GitHub Actions 手动触发

进入仓库的 **Actions -> Release -> Run workflow**，填写目标 `tag_name`（如 `v2.1.0`）并按需勾选 `prerelease` / `draft` 即可发起一次构建与发布。

---

## 启用 GitHub Pages 文档站

文档站使用官方 GitHub Pages Actions 部署（不污染 `gh-pages` 分支）。首次启用只需在 GitHub 网页端完成一次设置：

1. 打开仓库的 **Settings -> Pages**。
2. 在 **Build and deployment -> Source** 下拉框中选择 **GitHub Actions**。
3. 推送一次 `docs/` 变更，或在 **Actions -> Deploy Docs** 中点击 **Run workflow**。
4. 部署完成后，访问 `https://<你的用户名>.github.io/HoleConsoleApp/` 即可浏览在线文档站。

::: tip 自定义域名自动适配
`docs.yml` 会读取 `actions/configure-pages` 输出的 `base_path` 并自动注入 `DOCS_BASE` 环境变量：
- 默认使用 `<owner>.github.io/HoleConsoleApp/` 时自动以 `/HoleConsoleApp/` 作为资源前缀；
- 绑定自定义域名后自动切换为 `/`，无需手动修改 VitePress 配置。
:::

本地构建环境说明可参考 [项目架构与本地构建](/zh/dev/architecture)。
