# 编辑器离线 JavaScript 格式化库

适用范围：Android 代码编辑器的 JS 格式化，当前有效。

- 上游：<https://github.com/beautifier/js-beautify>
- 版本：1.15.4，与原先 CDN 加载版本一致。
- 下载包：<https://registry.npmjs.org/js-beautify/-/js-beautify-1.15.4.tgz>
- 包内文件：`package/js/lib/beautify.js`。
- 应用资源：[beautify.js](../../app/src/main/assets/beautify.js)，原样保留，文件头包含完整 MIT 许可证。
- 文件 SHA-256：`39263d870251ad62f71b6472af1db4af88df3f441d0f8a650013bf5a29082369`。

格式化器源码从 assets 延迟读取并缓存，内联到后台 WebView 页面；不再下载远程脚本。用户代码仍经每次请求独立的内存缓存键传入，作为格式化器的数据，不拼接进 HTML 或执行。JSON 和 HTML 沿用原有本地解析器，Markdown 保持原文。

升级时重新从指定版本包提取文件，保留许可证并更新版本、来源与摘要。内联脚本必须不包含 HTML 的 `</script` 结束序列。验证脚本格式化前后行为、重复格式化稳定性、中文/模板字符串/正则/结束标签、空文本和 `null`/`undefined`，并运行编辑器单元测试、编译和 lint；设备上覆盖断网首次格式化及撤销操作。
