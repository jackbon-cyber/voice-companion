# 心智状态契约对齐文档（应用侧副本）

本文件是**应用侧（`voice-companion`）**的心智状态契约副本，内容与底座
（`agent-platform`）的 `docs/contracts/mind-state-contract.md` **逐字相同**。

## 为什么有两份副本

底座构件**未发布到公共仓库**，跨仓库依赖在 clone 场景下不可解析 —— 因此应用侧不能直接依赖底座的 SPI 类，两边必须**各写一份实现**。

「各写一份」的风险是**漂移**：一边改了字段名，另一边还在读旧字段，而两边各自编译通过、各自测试全绿 —— 缺陷直到联调或线上才暴露。

本文件的作用是**给出唯一一份机器可解析的契约形态**：

- 底座侧的 `MindStateContractAlignmentTest` 校验「本文件 = 底座契约」
- 应用侧的 `MindStateContractAlignmentTest` 校验「本文件 = 应用契约」

两边合起来构成**双向校验**：任何一边改了契约而没改本文件，守护测试立刻失败。

**两份副本必须保持逐字相同** —— 由跨仓库一致性校验（SHA-256 指纹断言）守住。

## 契约形态（机器可解析）

下面的 JSON 块是**判据本体** —— 守护测试直接抽取并逐项比对。

```json contract-shape
{
  "mindStateRecordFields": ["id", "tenantId", "ownerKey", "dimension", "value", "confidence", "createdAt", "corrected"],
  "dimensions": ["emotion", "relationship", "preference", "turning_point", "trust"],
  "intentFields": ["intentSummary", "retrievalKeywords", "basisStateIds", "degraded"],
  "portIds": ["memory.mindstate", "memory.provenance", "memory.intent"],
  "confidenceRange": [0.0, 1.0],
  "provenanceBidirectional": true,
  "timeTruncationRequired": true,
  "intentBasisRequired": true,
  "intentReasoningReturnsOptional": true
}
```

### 字段语义

| 字段 | 语义 | 必填 | 约束 |
|---|---|---|---|
| `id` | 状态标识 | 是 | 非空白 |
| `tenantId` | 租户标识 | 是 | 非空白，缺省 `default` |
| `ownerKey` | 归属主体标识 | 是 | 非空白，缺省 `default` |
| `dimension` | 状态维度 | 是 | 必须是 `dimensions` 之一 |
| `value` | 推断出的判断内容 | 是 | 非空白 |
| `confidence` | 置信度 | 是 | 落在 `[0.0, 1.0]` |
| `createdAt` | 状态建立时刻 | 是 | 非空 |
| `corrected` | 是否已被用户纠正 | 是 | 布尔 |

| 意图字段 | 语义 | 必填 | 约束 |
|---|---|---|---|
| `intentSummary` | 意图摘要 | 是 | 非空白 |
| `retrievalKeywords` | 检索关键词 | 是 | 不得含空白项 |
| `basisStateIds` | 意图所依据的状态标识 | 是 | **不得为空** |
| `degraded` | 是否走了降级路径 | 是 | 布尔 |

## 作用域口径

心智状态按 **`(tenantId`, `ownerKey`)** 双重隔离。

- **读**：只返回当前作用域下的状态 —— 「检索不会返回别的主体的状态」是**结构性保证**，而非依赖调用方自觉传入过滤参数
- **写**：写入时带上当前作用域，不允许写入别的主体
- 作用域由存储层经注入的 `ScopeResolver` 自行解析，**不向调用方暴露「按指定主体检索」的口子**

## 时间截断要求

**不得出现创建时刻晚于当前时刻的状态。** 这不是数据清洗问题，而是**逻辑不可能**问题 —— 一条「未来的判断」会污染所有按时间排序的推理。

- 底座：`MindStateRecord.createdAt` 由写入方提供，`MindStatePort` 实现不得产出晚于当前时刻的记录
- 应用侧：离线提炼链路必须显式执行时间截断（`TimeCutoffGuard`）

## 降级语义

**降级必须显式可见，不得静默。**

| 端口 | 降级实现 | 降级标记 |
|---|---|---|
| `memory.mindstate` | `memory.mindstate.in-memory` | `PortCapability.DEGRADED = "true"` |
| `memory.provenance` | `memory.provenance.in-memory` | `PortCapability.DEGRADED = "true"` |
| `memory.intent` | `memory.intent.fallback` | `PortCapability.DEGRADED = "true"` |

降级事实经装配快照的 `portBindings` 段暴露，运行期可查「当前这条链路是不是降级的」。

## 意图必须标注依据

`basisStateIds` **不得为空**。

理由：无依据的意图就是**凭空猜测**，而它会被当作「推理结果」喂进检索 —— 检索越认真，错得越离谱。因此：

- 底座：`ReasonedIntent` 构造器直接拒绝空依据（抛 `IllegalArgumentException`）
- 底座：`IntentReasoningPort.reason(...)` 返回 `Optional<ReasonedIntent>` —— **冷启动（无任何可用状态）时返回 `Optional.empty()`**，而不是编一个无依据的意图

## 两处已知的形态差异

以下两处是**有意为之的差异**，不是缺陷。应用侧照此对齐即可。

### 差异一：`createdAt` 的类型

| 侧 | 类型 |
|---|---|
| 底座 | `java.time.Instant` |
| 应用侧 | 毫秒 `long`（沿用既有 `MemoryRecord`） |

两者**语义等价**（UTC 毫秒）。**字段名与顺序逐字一致** —— 一致性测试只断言**字段名与顺序**，不断言类型。

### 差异二：`MindStateRecord` 无 `scope()` 访问器

兄弟契约 `MemoryRecord.scope()` 提供了作用域访问器，而 `MindStateRecord` **没有**。

原因：底座契约模块**不依赖 `spi.memory`**（`MemoryScope`）—— 引入它会把「记忆作用域」这个概念硬绑进心智状态契约，而心智状态的作用域口径（`tenantId` + `ownerKey`）与情景记忆的作用域口径并非同一套东西。

**平台侧消费方直接读 `tenantId` / `ownerKey` 两个字段。** 应用侧若提供 `scope()` 便利方法，**不构成形态偏离** —— 字段集仍是判据。

## 变更纪律

改契约时**必须先改本文件**，再改代码，最后让两侧守护测试一起跑过。顺序反过来时，守护测试会先失败 —— 那正是它该做的事。
