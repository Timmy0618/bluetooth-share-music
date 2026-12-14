# Project Rules — SoundLink (bluetooth-share-music)

## Git Commit / Push / Tag Workflow

- 在此專案中，**commit、push、tag 一律視為同一套流程**，只要使用者要求 commit 或 push，就一次完成以下步驟，不需使用者另外提醒加 tag：
  1. 檢查最新的 `vX.Y.Z` tag 與 `app/build.gradle.kts` 中的 `resolvedVersionName`，將版本號遞增（預設遞增 patch，例如 `1.2.3` -> `1.2.4`，除非使用者指定版本號）。
  2. 將變更（含版本號更新）一起 commit（遵循 Conventional Commits，且不要納入 `.gemini/` 等本地工具目錄）。
  3. 建立對應的 annotated tag（`git tag -a vX.Y.Z -m "..."`）。
  4. 一次推送分支與 tag（`git push origin main vX.Y.Z`），讓 GitHub Actions 自動建置並發布 Release APK。
