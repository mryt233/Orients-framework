# `orient_framework` 独立前置

作者：mryt233

Minecraft `1.21.1` 的双加载器前置。`pure` 是纯逻辑，`loader` 是平台契约，`game` 是游戏共用层，`client` 是客户端共用层。`fabric` 与 `neoforge` 只打自己的平台实现与同一套四层代码。工程不读取任何内容仓的源码、构建输出或配置；内容包只在显式传给 ABI 门禁时作为只读样本。

## 离线构建

需要 JDK 21、Python 3.11+、Gradle Wrapper 8.12.1 与提前取得的共享依赖缓存。设置 `ORIENT_JDK21` 可以覆盖默认 JDK。为不写入原共享缓存，将 `wrapper/dists/gradle-8.12.1-bin`、`caches/modules-2`、1.21.1 的 Loom 全局映射与 NeoForm 工件／中间缓存复制到 `build/g/`，保留缓存相对路径；不要复制旧项目的 `.gradle`。`--gradle-home` 可以指定工程 `build/` 内的另一份可写缓存快照。没有依赖的全冷缓存不能凭空离线构建。

在工程根执行：

```powershell
python -B tools/build_framework.py --trial build/trial-0.2.2
```

该命令使用 `--offline`，运行 `pure / loader / game / fabric / neoforge` 五组单元测试，分别用 `:fabric:remapJar` 和 `:neoforge:jar` 产出生产映射 JAR。路径必须全新；试包不是发布件。省略 `--trial` 时输出到 `build/candidates/<MC>/<版本>/`，也拒绝覆盖。

## 门禁与制品

mryt233 改：`--candidate-label c1`、`c2`、`rc1` 等只给候选目录加阶段后缀，不改变包内 Runtime 或文件名。例如 `0.2.4` 的 C1 标签对应 `build/candidates/1.21.1/0.2.4-c1/`。候选目录独占创建，`c1`/`c2` 不能晋升，不能用作内容仓冻结取件源。

```powershell
python -B tools/check_architecture.py
```

```powershell
python -B tools/check_runtime_abi.py --side fabric --candidate build/trial-0.2.2 --equivalent
```

NeoForge 使用 `--side neoforge`。两端各自用对应生产映射；逐个附加 `--consumer <JAR>` 可验未重编内容包的直接 JVM 引用。`--equivalent` 是同版本搬迁的额外约束：原类、原语言字节和许可白名单。跨版本用 `--require-frozen-resources` 只锁十份语言字节及 Fabric 保留但未激活的历史混入，不限制新增类。端侧静态门禁及专用服不代表已验客户端或联机。

[`dist/1.21.1/0.2.2/manifest.json`](dist/1.21.1/0.2.2/manifest.json) 锁定历史原件，严禁以试包覆盖。未来标准候选只在已授权且过闸后用 `--promote --approval <回执.json>` 晋升。脚本拒绝现有版本目录、版本或哈希不匹配及试包；当前比较完整闸门回执的规则见对应批次。细节见[交接](HANDOVER.md)与[发布与兼容守则](docs/发布与兼容守则.md)。

## 将来的独立 Release 取件

mryt233 改：只把已晋升的双端 JAR 和既有 `snake_case` 格式的清单作为附件，不重新打包。消费仓自己的锁固定精确附件 URL、MC／Runtime／API／协议、平台映射、文件大小与 SHA-256。从兄弟目录或 `ORIENT_FRAMEWORK_DIR` 取件也必须过同一把锁；在线下载在 Gradle 之前完成，校验合格后原子提交到按哈希隔离的缓存。冷克隆需要在线引导或预置依赖和制品；离线构建本身不下载。见[发布与兼容守则](docs/发布与兼容守则.md)，此处不是已发布或已换锁的声明。
