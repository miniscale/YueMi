# 阅读web端

> 构建与资源同步细节见 [工程手册](../../docs/project-rules/build-commands.md)。本地 `pnpm build` 不会自动同步 APK assets；`scripts/sync.js` 仅在 `GITHUB_ENV` 存在时复制。下列浏览器版本保留为历史参考，未表示本次已逐版本验证。
> 使用 Vue 3 + TypeScript + Pinia 实现 web 书架和 web 源编辑。此目录为独立 pnpm/Vite 前端，不是 Gradle 子模块。

## 路由

- http://localhost:8080/ 书架
- http://localhost:8080/#/bookSource 书源编辑
- http://localhost:8080/#/rssSource 订阅源编辑

源调试会先保存当前源；从保存开始到调试连接关闭，重复点击或回车只保留一次请求。保存失败会显示原因，离开调试组件会关闭连接，迟到结果不会重新发起调试。多标签页的调试仍共享 App 的全局调试状态，暂不支持彼此独立运行。

## 兼容性

| ![IE](https://cdn.jsdelivr.net/npm/@browser-logos/edge/edge_32x32.png) | ![Firefox](https://cdn.jsdelivr.net/npm/@browser-logos/firefox/firefox_32x32.png) | ![Chrome](https://cdn.jsdelivr.net/npm/@browser-logos/chrome/chrome_32x32.png) | ![Safari](https://cdn.jsdelivr.net/npm/@browser-logos/safari/safari_32x32.png) |
| ---------------------------------------------------------------------- | --------------------------------------------------------------------------------- | ------------------------------------------------------------------------------ | ------------------------------------------------------------------------------ |
| Edge ≥ 85                                                              | Firefox ≥ 79                                                                      | Chrome ≥ 85                                                                    | Safari ≥ 14.1                                                                  |

## 开发

> 需要阅读 app 提供后端服务。要求 Node >= 20、pnpm >= 9；以下命令在本目录执行，默认开发端口为 8080（以 Vite 实际输出为准）。

```bash
pnpm install
pnpm dev
pnpm build
```
