# 本地验证报告：OCR 打通 + 文档级/部门级权限

- 验证时间：2026-12-06 14:20–14:55
- 环境：本地 Windows Docker（`D:\project\ai-kb-agent`），应用 `http://127.0.0.1:8080`，检索走 RAGFlow + Infinity
- 结论：**OCR 端到端可用；文档级授权在原有 USER/ROLE 基础上补齐 DEPT（部门），列表、命中测试、问答三条路径均按预期隔离，未发现越权**
- 生产环境未做任何改动（按约定：代码改动只在本地验证）

## 一、本次改了什么

| 类别 | 文件 | 说明 |
| --- | --- | --- |
| 新增 | `tools/ocr/Dockerfile` | RapidOCR + FastAPI 服务镜像化，模型随 wheel 内置，启动不联网 |
| 修改 | `docker-compose.yml` | 新增 `ocr` 服务（`mem_limit: 1g` + 健康检查）；app 注入 `OCR_ENABLED=true`、`OCR_ENDPOINT=http://ocr:8089/ocr` |
| 修改 | `docker-compose.local.yml` | 本地额外映射 `8089:8089`，方便直接打接口；生产不开 |
| 新增 | `db/migration/V3__doc_acl_dept.sql` | `sys_user` 增加 `dept` 字段 + 索引（`doc_acl` 表结构无需改） |
| 修改 | `DocAclService` | 新增 `DEPT` 主体类型，匹配用户 `dept`；`replace` 校验放行 `DEPT` |
| 修改 | `SysUser` / `AuthUser` / `JwtService` / `AuthService` / `OpenApiController` | 部门随登录态流转：落库 → 签发 JWT claim → 解析回 `AuthUser` |
| 修改 | `UserCreateRequest` / `UserUpdateRequest` / `UserAdminVO` / `UserAdminService` | 账号管理接口支持部门字段读写与校验 |
| 新增测试 | `DocAclServiceTest` 3 个用例 | 部门可见性、大小写不敏感、同部门其他人仍看不到"个人授权"文档 |

授权语义保持原样：**没有授权记录 = 租户内默认可见；有记录则只对列出的 USER/ROLE/DEPT 可见；ADMIN 始终可见**。过滤下推在 `RagService.rankedHits`，`ask` / `hit-test` / Agent 共用，所以"列表藏起来、问答还能答"的漏洞不存在。

## 二、OCR 验证

服务底座：`ai-kb-ocr`（RapidOCR，CPU），健康检查 `Up (healthy)`，常驻内存约 **158 MB**，镜像 1.2 GB。

单张 900×320 中文测试图（发票号 / 金额 / 巡检记录三行）：

```
发票号码：20260106
金额：人民币12800元
设备巡检记录A-07正常
```

- 识别准确率：三行全部正确（含 `：` 全角、`12800` 数字、`A-07` 编号）
- 延迟：首次 3490 ms（含模型加载），热态 875 ms / 1093 ms，三张平均 **1.8 s**
- 入库链路：图片上传 → `status=READY`、生成 1 个分片 → 分片正文即上面三行 → 用"发票号码 20260106 金额 12800"做命中测试，**能召回该图片文档**，说明 OCR 文本确实进了索引，不是只存在数据库里

## 三、权限矩阵验证

测试数据：docA(100) 授权 `DEPT=rd`；docB(101) 授权 `USER=rd_a`（同部门其他人也不该看到）。

| 账号 | 部门 | 列表 A | 列表 B | 命中 A | 命中 B | 问答引用 A | 拒答 | 结论 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| rd_a | rd | ✅ | ✅ | ✅ | ✅ | ✅ | 否 | 通过 |
| rd_b | rd | ✅ | ❌ | ✅ | ❌ | ✅ | 否 | 通过 |
| fin_a | fin | ❌ | ❌ | ❌ | ❌ | ❌ | 是 | 通过 |
| no_dept | 无 | ❌ | ❌ | ❌ | ❌ | ❌ | 是 | 通过 |
| admin | 无 | ✅ | ✅ | ✅ | ✅ | ✅ | 否 | 通过 |

关键点：

- `rd_b` 与 `rd_a` 同部门，但 docB 只授权给 `rd_a` 个人 —— **看不到**，证明部门维度没有把个人授权放大
- `fin_a` 与 `no_dept` 在三条路径（列表 / 命中 / 问答）全部隔离，问答直接**拒答**，答案里没有"86 万""通过验收"等原文
- admin 不受限，便于审计排障
- 普通用户 `rd_a` 调 `PUT /api/admin/doc/{id}/acl` 返回 **403**，无法自行改授权
- 授权传空数组后 `fin_a` 立刻能看到 docA 且能命中（恢复"默认可见"），再写回 `DEPT=rd` 又恢复隔离 —— 覆盖式保存没有残留

JWT 载荷实测：
```
user=admin  role=ADMIN dept=''    tenant=east
user=fin_a  role=USER  dept='fin' tenant=east
```

## 四、自动化测试

`mvn package` 共 **55 个单测全部通过**，其中 `DocAclServiceTest` 由 7 个增加到 10 个（新增部门用例）。

Flyway 迁移日志：
```
Migrating schema `ai_kb` to version "3 - doc acl dept"
Successfully applied 1 migration to schema `ai_kb`, now at version v3 (execution time 00:02.668s)
```

验证脚本与原始数据：
- `D:\dev\tmp\verify\acl-ocr-verify.ps1`（全链路，含上传/授权/矩阵/OCR）
- `D:\dev\tmp\verify\matrix-rerun.ps1`（等索引就绪后重跑矩阵）
- `D:\dev\tmp\verify\acl-ocr-verify.json`、`matrix-rerun.json`（每次运行的可复核数据）

## 五、遗留与注意事项

1. **存量 token 需重新登录**：dept 是新增 claim，已签发的旧 token 里没有，解析出来是 `null`，此时看不到 DEPT 受限文档（不会被误放大权限，只是偏保守）。
2. **生产仍是 `OCR_ENABLED=false`、没有 ocr 服务**：要在生产开 OCR，需把 `tools/ocr` 与新 compose 片段一并上机（约多 160 MB 内存），这一步等你明确指示再做。
3. **扫描 PDF 有上限**：`pdf-max-pages=30`、`pdf-render-dpi=150`，超页数只解析前 30 页；大文件建议拆分或调参。
4. **首次识别偏慢**：冷启动约 3.5 s，之后约 1 s/张（CPU）。批量导入图片建议串行排队，避免 1 GB 内存上限被打爆。
5. **暂无前端**：本次只做 API 与脚本验证，账号部门字段、文档授权需要前端页面的话还得补 UI。
