# 星澜 RTC 客户端维护指南

当前在单个 app 模块中按包分层。源码根目录为 `app/src/main/java/cn/duxinglan/rtc/client`。

| 修改目标 | 入口 | 责任 |
| --- | --- | --- |
| 页面和权限 | MainActivity、ui/call/CallScreen | 前后台处理、权限申请、展示状态、挂接与释放渲染器 |
| 通话生命周期 | call/CallViewModel、CallState | 对外提供只读 StateFlow，管理通话队列、重连和共享 EGL |
| 单次连接 | call/CallSession | 组织端点初始化、SDP 协商、发布、超时和统计 |
| 信令协议 | signaling/SignalSocket、SignalCodec | WebSocket 生命周期、端点校验、JSON 编解码 |
| 媒体 | media/Capture、MediaTracks、SdpOperations | 采集、收发轨道、MID 映射和 SDK 异步操作 |

## 状态与线程

- 页面将操作交给 ViewModel，订阅 CallState。CallPhase.Joined 表示首轮应答已发出，实际媒体连通性还要看 ICE 和持续增长的统计值。
- WebSocket、相机事件及连接状态回调通过 CallSession.post 回到同一个串行队列。SDP 回调直接完成当前等待的 Future，回调再排到该队列会造成自我等待。
- 本地 Offer 发出后只暂缓下一次发布。服务端 Offer 冲突时先回滚，再应答并按最新发布意图重新协商。
- MediaTracks 统一刷新 transceiver 列表。SDK 刷新列表会释放旧包装对象，其他位置不要缓存这些对象或自行获取列表。

## 资源与重连

一次连接拥有独立的 SignalSocket、PeerConnection、采集资源和定时器。重连先关闭旧会话，只继承麦克风、静音和摄像头开关，重新申请端点。主动退出取消重连并清空状态。页面释放渲染器，ViewModel 清理时释放共享 EGL 和队列。

## 验证

执行 `./gradlew :app:assembleDebug :app:testDebugUnitTest`。现有示例测试未覆盖 RTC。联调使用手机与浏览器 Demo，依次验证仅接收、双向发布、撤销恢复、并发发布和断线重连。重连倒计时内退出后应保持空闲。
