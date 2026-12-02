# legacy/ — 旧版主题代码

基于 Android View 体系实现的旧版主题功能代码，保留为兼容入口。

> 当前仅保留 `ThemeConfigFragment.kt` 作为旧设置入口；主题列表见 [manage/](../manage/README.md)，应用主题见 [application/](../application/)。

## 文件说明

| 文件                           | 用途                                                                                                                                                                                                               |
| ------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `ThemeConfigFragment.kt`       | 旧版主题配置 PreferenceFragment，通过 XML PreferenceScreen 展示底层偏好配置项（主题色、背景图、虚化、导航栏透明等），同时作为枢纽跳转至应用主题管理、顶栏/底栏/气泡管理、封面配置等子页面。入口：我的 → 主题设置。 |
| `ThemeListDialog.kt`（已移除） | 历史主题列表 Dialog，当前使用 `../manage/ThemeManageActivity.kt`。                                                                                                                                                 |

## 子目录

- [appTheme/](appTheme/README.md) — 旧版应用主题管理历史说明，生产实现已迁至 `../application/`。
