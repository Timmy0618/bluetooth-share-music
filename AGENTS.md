# Project Rules — SoundLink (bluetooth-share-music)

## Git 分支與發布流程

- `main`：開發分支。使用者要求 commit 或 push 時，只 commit 並推送 `main`，不升版本號、不加 tag。
- `release`：發布專用分支，永遠指向最新已發布的版本；只從 `main` fast-forward，不直接在上面 commit。
- Commit 遵循 Conventional Commits，且不要納入 `.gemini/` 等本地工具目錄。

使用者要求「發布 / release / 出新版」時，一次完成以下步驟：
  1. 檢查最新的 `vX.Y.Z` tag 與 `app/build.gradle.kts` 中的 `resolvedVersionName`，將版本號遞增（預設遞增 patch，例如 `1.2.3` -> `1.2.4`，除非使用者指定版本號）。
  2. 在 `main` 將變更（含版本號更新）一起 commit。
  3. 將 `release` fast-forward 到 `main`（`git fetch . main:release`），並在該 commit 建立 annotated tag（`git tag -a vX.Y.Z -m "..." release`）。
  4. 一次推送（`git push --atomic origin main release vX.Y.Z`），讓 GitHub Actions 自動建置並發布 Release APK。
