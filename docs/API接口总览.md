---
title: AI Study RAG 接口总览
tags: [AI-Study-RAG, API, Obsidian]
updated: 2026-09-25
---

# AI Study RAG 接口总览

> [!info] 阅读说明
> 本文根据当前项目的 5 个 Controller、请求 DTO 和相关业务校验整理，共 **16 个 HTTP 接口**。本地默认地址为 `http://localhost:8080`。`必填`表示请求必须带该参数，或业务代码明确要求它非空；`建议填写`表示实际使用需要，但当前代码没有完整校验；`可选`表示省略后仍有定义明确的行为。JSON 示例中的 ID 仅为示意，须替换为自己数据库中的真实 ID。

## 目录

- [[#通用约定]]
- [[#接口速查]]
- [[#文件接口]]
- [[#文档接口]]
- [[#问答接口]]
- [[#评测接口]]
- [[#测试接口]]
- [[#字段字典与使用提醒]]

## 通用约定

- 路径中的 `{id}`、`{documentId}`、`{datasetId}`、`{runId}` 必须替换为实际数字。
- `GET`、`DELETE` 的查询参数放在 URL `?key=value` 中；普通 `POST` 使用 `Content-Type: application/json`；文件上传使用 `multipart/form-data`。
- 成功时通常返回 `{"code":200,"message":"success","data":...}`。`/document/add` 成功时没有业务数据，`data` 可能为 `null`。
- 业务异常返回相应 HTTP 状态码，并使用相同的 `code/message/data` 结构。例如缺少必填查询参数为 400，资源不存在为 404，归属不符为 403，同一知识库重复上传为 409。
- 本项目**没有登录令牌接口**。多处接口依赖请求中的 `userId` 校验归属；`/document/list`、`/document/add` 和评测接口没有统一的用户鉴权。不能把传 `userId` 等同于真正的身份认证。

## 接口速查

| 分类 | 方法 | 路径 | 用途 |
|---|---|---|---|
| 文件 | POST | `/file/upload` | 上传文件并异步处理 |
| 文件 | GET | `/file/{documentId}/download-url` | 获取 MinIO 临时下载链接 |
| 文档 | GET | `/document/{id}/status` | 查看处理状态 |
| 文档 | POST | `/document/{id}/retry` | 重试失败文档 |
| 文档 | GET | `/document/list` | 查询全部文档 |
| 文档 | POST | `/document/add` | 手动新增文档记录 |
| 文档 | DELETE | `/document/delete/{id}` | 删除文档及关联数据 |
| 问答 | POST | `/chat/ask` | 检索并生成带引用的回答 |
| 评测 | POST | `/eval/datasets` | 新建评测数据集 |
| 评测 | GET | `/eval/datasets` | 列出评测数据集 |
| 评测 | POST | `/eval/cases` | 新建评测题 |
| 评测 | GET | `/eval/datasets/{datasetId}/cases` | 列出数据集中的题 |
| 评测 | POST | `/eval/runs` | 执行评测 |
| 评测 | GET | `/eval/runs/{runId}/results` | 查看逐题结果 |
| 评测 | GET | `/eval/runs/{runId}/diagnosis` | 查看瓶颈诊断 |
| 测试 | GET | `/test` | 简单启动检查 |

## 文件接口

### `POST /file/upload` — 上传文件

**传入格式：** `multipart/form-data`。

| 参数 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `file` | 文件 | 必填 | 不能是空文件；支持 `txt`、`md`、`docx`、`pdf`，最大 50 MB；内容还会按格式校验。 |
| `userId` | 整数 | 必填 | 正整数；必须是目标知识库所属用户。 |
| `knowledgeBaseId` | 整数 | 必填 | 正整数；知识库必须存在。 |

```bash
curl -X POST 'http://localhost:8080/file/upload' \
  -F 'file=@/绝对路径/示例.pdf' \
  -F 'userId=1' \
  -F 'knowledgeBaseId=1'
```

`data` 含 `documentId`、`fileName`、`objectKey`、`status`。上传成功只代表文件已接收并提交异步处理；请继续调用状态接口。相同文件内容在同一知识库内重复上传会返回 409。

### `GET /file/{documentId}/download-url` — 获取下载链接

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `documentId` | 路径 | 整数 | 必填 | 目标文档 ID。 |
| `userId` | 查询 | 整数 | 必填 | 正整数，且必须是文档所属用户。 |

示例：`GET /file/2/download-url?userId=1`。`data` 是 MinIO 临时下载 URL；旧的本地文件记录不支持此接口。

## 文档接口

### `GET /document/{id}/status` — 查询处理状态

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `id` | 路径 | 整数 | 必填 | 文档 ID。 |
| `userId` | 查询 | 整数 | 必填 | 正整数，且必须是文档所属用户。 |

示例：`GET /document/2/status?userId=1`。`data` 含 `documentId`、`status`、`statusName`、`processError`、`updateTime`。

### `POST /document/{id}/retry` — 重试失败文档

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `id` | 路径 | 整数 | 必填 | 文档 ID。 |
| `userId` | 查询 | 整数 | 必填 | 正整数，且必须是文档所属用户。 |

示例：`POST /document/2/retry?userId=1`，无需请求体。仅 `FAILED` 状态可重试，否则返回 409。返回格式与状态接口相同。

### `GET /document/list` — 查询文档列表

无传入参数。`data` 为文档记录数组；**当前实现返回全部文档，没有用户或知识库筛选**。

### `POST /document/add` — 手动新增文档记录

**传入格式：** JSON。这个接口只向 MySQL 新增一条 `PENDING` 文档记录，**不会上传文件，也不会自动提交解析任务**；一般上传文件请使用 `/file/upload`。

| 字段 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `name` | 字符串 | 建议填写 | 文档名；数据库列非空，但接口没有主动校验。 |
| `fileUrl` | 字符串 | 可选 | 旧版本地文件路径；与 MinIO 字段按存储方案选择。 |
| `storageType` | 字符串 | 可选 | MinIO 文档通常为 `MINIO`。 |
| `objectKey` | 字符串 | 可选 | MinIO 对象键。 |
| `bucketName` | 字符串 | 可选 | MinIO 桶名。 |
| `fileSize` | 整数 | 可选 | 文件大小，单位字节。 |
| `contentType` | 字符串 | 可选 | MIME 类型。 |
| `fileHash` | 字符串 | 可选 | SHA-256 文件摘要；数据库有相关唯一约束。 |
| `type` | 字符串 | 可选 | 文件扩展名，例如 `pdf`。 |
| `userId` | 整数 | 建议填写 | 文档所属用户；接口未校验。 |
| `knowledgeBaseId` | 整数 | 建议填写 | 所属知识库；接口未校验。 |

```json
{
  "name": "示例.pdf",
  "storageType": "MINIO",
  "objectKey": "替换为已存在的对象键",
  "bucketName": "替换为实际桶名",
  "type": "pdf",
  "userId": 1,
  "knowledgeBaseId": 1
}
```

### `DELETE /document/delete/{id}` — 删除文档

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `id` | 路径 | 整数 | 必填 | 文档 ID。 |
| `userId` | 查询 | 整数 | 必填 | 正整数，且必须是文档所属用户。 |

示例：`DELETE /document/delete/2?userId=1`。正在等待或处理中的文档不能删除。`data` 包含 `documentId`、`documentDeleted`、`chunkDeletedCount`、`fileDeleted`、`filePath`、`objectKey`。此操作会尝试删除文档、切片、向量和存储文件；其中向量或文件删除失败可能被记录为日志／结果字段，不能只看 HTTP 200 判断所有外部资源都已清理。

## 问答接口

### `POST /chat/ask` — 检索并回答

**传入格式：** JSON。

| 字段 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `question` | 字符串 | 必填 | 不能是空白；检索服务明确检查。 |
| `userId` | 整数 | 可选 | 按用户筛选文档；建议实际使用时提供。 |
| `knowledgeBaseId` | 整数 | 可选 | 限定单个知识库。 |
| `knowledgeBaseIds` | 整数数组 | 可选 | 限定多个知识库。 |
| `documentId` | 整数 | 可选 | 限定单个文档。 |
| `documentIds` | 整数数组 | 可选 | 限定多个文档。 |
| `documentType` | 字符串 | 可选 | 按单个文件类型筛选，例如 `pdf`。 |
| `documentTypes` | 字符串数组 | 可选 | 按多个文件类型筛选。 |

```json
{
  "question": "ORBIT-4827 的会议几点开始？",
  "userId": 1,
  "knowledgeBaseId": 1
}
```

返回 `data` 含 `question`、`answer`、`retrievedCount`、`vectorDimension`、`sources`。每个 `sources` 元素包括 `citationIndex`、`documentId`、`chunkIndex`、`content`、`compressedContent` 以及检索分数／来源字段；回答中的 `[1]` 等引用序号对应 `sources[].citationIndex`。`knowledgeBaseId` 与 `knowledgeBaseIds`、`documentId` 与 `documentIds` 可以一起提供，去重后合并筛选。不提供筛选条件时，范围可能扩大到全部已处理文档。

## 评测接口

> [!tip] 典型顺序
> 创建数据集 → 添加评测题 → 运行评测 → 查看逐题结果和诊断。当前接口没有修改／删除数据集和题目的 HTTP 路由。评测运行会调用真实问答链路；如果启用模型裁判，还会产生额外模型请求。

### `POST /eval/datasets` — 创建数据集

**传入格式：** JSON。

| 字段 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `name` | 字符串 | 建议填写 | 数据集名称；数据库列非空，但接口未主动校验。 |
| `description` | 字符串 | 可选 | 描述。 |
| `knowledgeBaseId` | 整数 | 可选 | 记录数据集归属；**运行时不会自动作为检索过滤条件**。 |

```json
{"name":"PDF 基础问答评测","description":"三道事实题","knowledgeBaseId":1}
```

`data` 为新建的 `EvalDataset`，含 `id`、上述字段及 `createTime`。

### `GET /eval/datasets` — 列出数据集

无传入参数。`data` 为数据集数组，按 ID 倒序。

### `POST /eval/cases` — 创建评测题

**传入格式：** JSON。

| 字段 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `datasetId` | 整数 | 建议填写 | 所属数据集 ID；接口未显式校验，但缺少它会使题目无法按数据集参与运行。 |
| `question` | 字符串 | 建议填写 | 评测问题；运行时问答链路要求非空。 |
| `expectedAnswer` | 字符串 | 可选 | 参考答案，供模型裁判比较；建议填写。 |
| `goldenChunks` | 对象数组 | 可选 | 正确证据片段；要计算有意义的 Recall/Hit/MRR，应填写。 |
| `requiredKeywords` | 字符串数组 | 可选 | 答案应包含的关键词，供模型裁判参考。 |
| `questionType` | 字符串 | 可选 | 自定义题型标签。 |
| `difficulty` | 字符串 | 可选 | 自定义难度标签。 |

`goldenChunks` 的每项为 `{"documentId":2,"chunkIndex":3}`；两个字段都应提供，否则该项无法用于命中计算。

```json
{
  "datasetId": 1,
  "question": "文档要求什么审核产物？",
  "expectedAnswer": "一份两页的检查清单。",
  "goldenChunks": [{"documentId": 2, "chunkIndex": 3}],
  "requiredKeywords": ["检查清单"],
  "questionType": "fact",
  "difficulty": "easy"
}
```

新题默认 `enabled=1`。`data` 为新建题目；其中 `goldenChunks` 和 `requiredKeywords` 在返回实体中是 JSON **字符串**，不是原始数组。

### `GET /eval/datasets/{datasetId}/cases` — 查看数据集题目

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `datasetId` | 路径 | 整数 | 必填 | 数据集 ID。 |

示例：`GET /eval/datasets/1/cases`。`data` 为题目数组，按 ID 正序；包含停用题目。

### `POST /eval/runs` — 执行评测

**传入格式：** JSON。

| 字段 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `datasetId` | 整数 | 必填 | 服务明确检查；只运行该数据集中 `enabled=1` 的题。 |
| `runName` | 字符串 | 可选 | 本次运行名称。 |
| `filter` | 对象 | 可选 | 检索范围；建议指定 `userId`、`knowledgeBaseId`，必要时指定 `documentId`。 |

`filter` 可包含：

| `filter` 字段 | 类型 | 要求 | 说明 |
|---|---|---|---|
| `userId` | 整数 | 可选 | 用户筛选。 |
| `knowledgeBaseId` / `knowledgeBaseIds` | 整数 / 整数数组 | 可选 | 单个／多个知识库。 |
| `documentId` / `documentIds` | 整数 / 整数数组 | 可选 | 单个／多个文档。 |
| `documentType` / `documentTypes` | 字符串 / 字符串数组 | 可选 | 文件类型。 |
| `status` | 整数 | 可选 | 文档处理状态；缺省按 `1`（SUCCESS）检索。 |

```json
{
  "datasetId": 1,
  "runName": "首轮基线评测",
  "filter": {"userId": 1, "knowledgeBaseId": 1, "documentId": 2}
}
```

`data` 为运行汇总，含 `runId`、`caseCount`、`avgRecallAt5`、`hitRateAt5`、`avgMrr`、`citationValidRate`、`missingCitationRate`、`avgLatencyMs` 及各项模型裁判平均分。**即使没有题目，也会创建一条 0 题运行记录**；运行后先核对 `caseCount`。若裁判未启用或失败，裁判平均分可能是 0，应结合逐题 `judgeErrorMessage` 判断，不能直接解释为答案质量 0 分。

### `GET /eval/runs/{runId}/results` — 查看逐题结果

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `runId` | 路径 | 整数 | 必填 | 运行 ID。 |

示例：`GET /eval/runs/1/results`。每题返回 `caseId`、`answer`、`retrievedChunks`、`recallAt5`、`hitAt5`、`mrr`、引用指标、`latencyMs`、裁判各项分数／理由及 `errorMessage`、`judgeErrorMessage`。`retrievedChunks` 是 JSON **字符串**，如需逐项分析可再解析一次。

### `GET /eval/runs/{runId}/diagnosis` — 查看评测诊断

| 参数 | 位置 | 类型 | 要求 | 说明 |
|---|---|---|---|---|
| `runId` | 路径 | 整数 | 必填 | 运行 ID。 |

示例：`GET /eval/runs/1/diagnosis`。`data` 含 `runId`、`caseCount`、`primaryBottleneck`、`summary`、`items`；每个诊断项提供优先级、受影响题目数、原因及建议动作。

## 测试接口

### `GET /test` — 基础存活检查

无传入参数。成功时 `data` 为 `AI Study RAG 项目启动成功`。此接口只说明 Web 应用能响应，**不能证明 MySQL、MinIO、Qdrant 或模型 API 的完整链路正常**。

## 字段字典与使用提醒

| 字段 | 含义 |
|---|---|
| `userId` | 项目中的用户 ID。当前项目没有公开的用户创建／登录接口。 |
| `knowledgeBaseId` | 知识库 ID。当前项目没有公开的知识库创建接口。 |
| `documentId` / `id` | 文档 ID；上传接口返回 `documentId`。 |
| `datasetId` | 评测数据集 ID；创建数据集接口返回 `id`。 |
| `runId` | 评测运行 ID；执行评测接口返回。 |
| `chunkIndex` | 文档内片段序号，评测金标准用 `documentId + chunkIndex` 标识。 |
| `status` | 文档状态：`0=PENDING`、`1=SUCCESS`、`2=FAILED`、`3=PROCESSING`。 |

> [!warning] 关于“必填”
> 当前多数 JSON DTO 没有 `@Valid` / `@NotNull` 注解。因此表中“建议填写”的字段虽对正常业务很重要，却不能说接口已经严格保证其必填；错误可能直到数据库写入或后续处理时才暴露。
