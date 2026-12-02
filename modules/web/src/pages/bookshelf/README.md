# 「阅读3.0」 web 端（历史说明）

> 当前版本支持在连接设置中指定后端地址。命令从 `modules/web/` 执行；当前路由入口见 [bookRouter.ts](../../router/bookRouter.ts)，统一开发说明见 [模块 README](../../../README.md)。

本程序为「阅读3.0」的配套 web 端，需要保证手机和电脑在同一局域网内，然后手机端打开 web 服务。

~~在线地址 http://alanskycn.gitee.io/vip/reader/~~

## 具体实现

使用 Vue3 开发

## 功能特性

- 本地存储阅读记录与设置
- 阅读主题切换
- 夜间模式
- 字号调节
- 字体调节
- 阅读宽度调节

## 使用方法

```shell
pnpm install
#安装项目
pnpm dev
#开发模式
pnpm build
#打包
pnpm lint:fix
#格式化代码
```

- 调试的时候可以修改.env.development里面的地址连接手机端调试
