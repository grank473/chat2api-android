# Chat2API Android

安卓版 Chat2API：把你自己在 DeepSeek / GLM（智谱清言）/ Kimi / Qwen AI（国际版）
官方网页端的登录态，转换成本地 OpenAI 兼容 API（默认 http://127.0.0.1:8080/v1）。

## 来源与许可
本项目移植自开源项目 [xiaoY233/Chat2API](https://github.com/xiaoY233/Chat2API)（GPL-3.0），
各服务商的网页协议、token 提取位置与 DeepSeek PoW wasm 均来自该项目。
本仓库同样以 GPL-3.0 发布（见 LICENSE），APK 与源码对应。

## 风险提示
- 这是使用你自己的账号网页登录态转发请求，可能违反各平台服务条款，
  有封号、限流、登录态失效的风险，重要账号慎用，小号优先。
- Token 只保存在 App 私有存储（Android Keystore 加密），只发送到各平台官方域名。
- 本地 API 默认只监听 127.0.0.1；开启局域网监听后同网设备可访问，务必设置 API Key。

## 用法
1. 打开 App，逐个服务商点「登录」在内置浏览器登录官方站（或手动粘贴 token）。
2. 点「启动服务」，复制 Base URL 与模型名填到你的客户端。
3. 先用 App 内置测试聊天验证，再接外部客户端。

## 已移植 / 未移植
- 已移植：DeepSeek、GLM、Kimi、Qwen AI（国际），流式 + 非流式。
- 暂未移植：MiniMax、千问国内版、Z.ai、Perplexity、MiMo。
- 不支持：tool calling（工具调用）、图片/文件上传、多账号轮换。

## 构建
GitHub Actions：gradle 8.7 + AGP 8.5.2 + compileSdk 34 + Java 17，`gradle assembleDebug`。
