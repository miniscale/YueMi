# 脚本权限：当前实现与历史方案

> 本目录保留早期按书源权限提案。下面说明当前工作树的实现入口；提案中的类名、数据模型和验收步骤不等于已实现功能。脚本权限是应用内能力开关，区别于 Android 系统运行时授权。

## 当前实现

- **作用域是全局**，不是按书源保存。配置由 [`ScriptPermissionConfig`](../../app/src/main/java/io/legado/app/help/config/ScriptPermissionConfig.kt) 持有，使用默认 SharedPreferences 的 `script_permission_${permission.name}` 独立布尔键；未设置时默认允许，以兼容既有脚本。页面通过 StateFlow 获取快照，设置变更后更新页面状态。
- **启动安装动态查询**：[`App`](../../app/src/main/java/io/legado/app/App.kt) 调用 `initialize()`，将配置接入 [`ScriptPermissionPolicy`](../../modules/rhino/src/main/java/com/script/rhino/ScriptPermission.kt)。每次能力检查读取当前设置，已有 Rhino scope 不应把旧授权当作永久凭证。
- **入口与交互**：[`PermissionManageActivity`](../../app/src/main/java/io/legado/app/ui/permission/PermissionManageActivity.kt) 与 [`PermissionManageScreen`](../../app/src/main/java/io/legado/app/ui/permission/PermissionManageScreen.kt) 提供全局开关。这里没有按源选源页，也没有提案中的 `perm_${sourceKey}` JSON 存储。

## 能力与执行边界

| 能力                  | 当前执行入口与行为                                                                                                                                                                                                                                                                                                                                     |
| --------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Cookie 读 / 写 / 删   | [`ScriptCookieStore`](../../app/src/main/java/io/legado/app/help/http/ScriptCookieStore.kt) 是脚本门面；被禁操作抛出 `SecurityException`。关闭删除权限时读取不触发原 `CookieStore.getCookie()` 的超长裁剪副作用；空值写入另需删除权限，`setWebCookie` 同时要求写与删除。原生网络栈仍使用 CookieStore，不能将这些开关理解成全部网络 Cookie 的隔离策略。 |
| Book 读 / 修改 / 删除 | [`ScriptPermissionAccess`](../../modules/rhino/src/main/java/com/script/rhino/ScriptPermissionAccess.kt) 在宿主对象属性和方法访问处检查，并追踪返回的可变别名。具体成员分类以该文件为准。                                                                                                                                                              |
| Java / Android 类访问 | [`RhinoClassShutter`](../../modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt) 结合 `ScriptPermissionAccess` 的包前缀映射检查 `java.lang`、`java.io`、`java.net`、`android.content`、`android.net`、`android.os`。开启设置也不能解除硬编码敏感类与成员禁令。                                                                           |
| Toast / 长 Toast      | [`JsExtensions.toast/longToast`](../../app/src/main/java/io/legado/app/help/JsExtensions.kt) 在关闭 Toast 时静默返回；仅关闭长 Toast 时降级为普通 Toast。提案中的自定义毫秒时长不是当前此开关的行为。                                                                                                                                                  |

这些入口说明已有约束，不构成“所有脚本宿主 API 均已隔离”的承诺；新增脚本能力仍需检查注入对象、返回值和缓存方法引用的完整路径。

## 历史方案

- [按书源脚本权限管理方案](./按书源脚本权限管理方案.md)：早期能力拆分、按源存储与界面设想。
- [权限管理补全方案](./权限管理补全方案.md)：早期分阶段实施草案。

历史正文保留当时的假设与路径，不自动迁移、归档或删除。修改当前实现时先查上方源码，再决定是否需要新方案。
