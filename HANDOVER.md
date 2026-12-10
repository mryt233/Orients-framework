# 前置独立工程交接

作者：mryt233

- 复制来源：火锅仓提交 `5e29602b962072028caa08a5eac39a35b52551de`。F1 只读复制四层、两端平台源码与测试；NeoForge 的 `NeoForgeFrameworkRuntime` 从原 `src/runtime/java` 复制到独立前置的 `src/main/java`。
- `framework/` 是唯一框架演进源。`mod/framework/` 与火锅内的平台实现仍是暂留 `0.2.2` 快照。F2a 只让面条与台式直接引用独立目录的冻结原件；本批没有改变两家消费锁，也没有切换火锅。
- `dist/1.21.1/0.2.2/` 是火锅 `0.4.1-beta` 的内嵌前置原字节，不可替换。`dist/1.21.1/0.2.3/` 是依 F3 回执晋升的双端独立制品，API `0.1.0-pre`、协议 `1` 不变。重新构建只能先放 `build/`，不得覆盖任一发行目录。
- Fabric 保留未启用的 `BlockEntityRenderDataMixin`，不声明 Mixin 配置；火锅自有的材质接线不迁入。NeoForge 前置入口属于独立模组，绑定自己的模组总线。
- **当前停在 C3，已本地晋升，待最终复核（mryt233 改）**：Runtime `0.2.4`，API `0.1.0-pre`，协议 `1`。唯一最终候选在 `build/candidates/1.21.1/0.2.4-rc1/`；六组 166 项、双端 12 场专用服及两个图形/集成世界场次均通过。严格按回执复制至 [`dist/1.21.1/0.2.4/`](dist/1.21.1/0.2.4/manifest.json)，不得覆盖。详细实测与复核入口见 [0.2.4 验收报告](docs/0.2.4_验收报告.md)。
- C3 不开放内容接线、外部冷克隆在线引导、Git 公开发布或 `F2b` 切换/清退。历史证据保留：[F1 验收报告](docs/F1_验收报告.md)、[F2a 验收报告](build/f2a-backup/F2a_验收报告.md)、[F3 验收报告](docs/F3_验收报告.md)、[C1](docs/C1_验收报告.md)、[C2](docs/C2_验收报告.md)。
