# 写接口全量回归报告

- 时间: 2026-12-12 00:37:11
- 服务: http://localhost:18801
- 结果: 总计 46 条, 通过 46, 失败 0

| No | 结果 | 分组 | 用例 | 期望 | 实际 |
| --- | --- | --- | --- | --- | --- |
| 1 | PASS | A-新增 | POST 新增返回新 pk | 200 且 pk 是 36 位 UUID | code=200 pk=2a0393c7-d55f-43b8-8380-8322dd29f292 |
| 2 | PASS | A-新增 | 响应 _present 含三个提交列 | 包含 name/nickName/detail | name,nickName,detail |
| 3 | PASS | A-新增 | 响应不外泄 created/updated/deleted | 无系统字段 | _present,adviser,courseCount,detail,exams,info,isBig,name,nickName,pk,students,studentsCount,teachers |
| 4 | PASS | A-新增 | GET 按 pk 取回新增值 | name=写测班A detail=detail-A | name=写测班A detail=detail-A |
| 5 | PASS | A-新增 | POST 带 pk 时强制生成新 pk, 不覆盖原记录 | 新 pk != c01 且 c01 未被改 | newPk=9b1502d8-c66e-40f0-a17a-7acfef56ee55 c01=高一(1)班 |
| 6 | PASS | A-新增 | PUT 不带 pk 等同新增 | 200 且有 pk | code=200 pk=5535675d-82f6-4ae9-b4a3-09536b96f5db |
| 7 | PASS | B-更新 | PATCH 只改 name, detail 保持原值 | name=写测班A改 detail=detail-A | name=写测班A改 detail=detail-A |
| 8 | PASS | B-更新 | PATCH 声明列并传 null 时写 null | detail 变成 NULL | detail=<NULL> |
| 9 | PASS | B-更新 | PATCH 不带 _present 返回 500005 | 业务码 500005 | code=500005 |
| 10 | PASS | B-更新 | PATCH 空 _present 数组返回 500005 | 业务码 500005 | code=500005 |
| 11 | PASS | B-更新 | PATCH 不存在的 pk 返回 500004 | 业务码 500004 | code=500004 |
| 12 | PASS | B-更新 | _present 里塞系统字段 deleted 不应改到库 | 请求成功且 deleted 仍为 0 | code=200 deleted=0 |
| 13 | PASS | B-更新 | PUT 带 pk 与 _present 只改声明列 | nickName 仍是 WA | nickName=WA |
| 14 | PASS | B-更新 | 更新后 updated 刷新, created 不变 | updated 变化且不等于 created | before=2026-12-12 00:37:07 after=2026-12-12 00:37:07/2026-12-12 00:37:09 |
| 15 | PASS | C-关系 | 一对一: 挂班主任 t38 | adviser_pk=t38 | adviser_pk=t38 |
| 16 | PASS | C-关系 | 一对一: 装载回来是 t38 | adviser.pk=t38 | adviser.pk=t38 |
| 17 | PASS | C-关系 | 一对一: 换班主任为 t01 | adviser_pk=t01 | adviser_pk=t01 |
| 18 | PASS | C-关系 | 一对一: 传 null 解除班主任关系 | adviser_pk=NULL 且没有新增教师行 | adviser_pk=<NULL> teacher=38/38 |
| 19 | PASS | C-关系 | 一对多: 把 s001 转入新班 | s001 属于 2a0393c7-d55f-43b8-8380-8322dd29f292 | clazz_pk=2a0393c7-d55f-43b8-8380-8322dd29f292 |
| 20 | PASS | C-关系 | 一对多: 装载回来含 s001 | students 含 s001 | s001 |
| 21 | PASS | C-关系 | 多对多: 挂教师 t38 | 中间表 1 行 | rows=1 |
| 22 | PASS | C-关系 | 多对多: 重复挂同一教师仍只有 1 行 | 1 行且无 deleted=1 历史行 | rows=1 deleted1=0 |
| 23 | PASS | C-关系 | 多对多: 装载回来含 t38 | teachers 含 t38 | t38 |
| 24 | PASS | C-关系 | 关系未写进 _present 时不动 | 中间表仍 1 行 | rows=1 |
| 25 | PASS | C-关系 | 多对多: 空数组清空关系 | 中间表 0 行 | rows=0 |
| 26 | PASS | F-事务 | 子实体不存在时主表更新一并回滚 | 500004 且 name 未变 | code=500004 name=NULL |
| 27 | PASS | D-删除 | 重新挂上 t38 作为级联验证前置 | 中间表 1 行 | rows=1 |
| 28 | PASS | D-删除 | DELETE 返回受影响行数 1 | data=1 | data=1 |
| 29 | PASS | D-删除 | 主表标记 deleted=1 | deleted=1 | deleted=1 |
| 30 | PASS | D-删除 | 中间表关系行被物理清掉 | 0 行 | rows=0 |
| 31 | PASS | D-删除 | 删除后 GET 按 pk 查不到 | data 为 null | code=200 data= |
| 32 | PASS | D-删除 | 删除后 count 减少 1 | count=14 | count=14 |
| 33 | PASS | D-删除 | 重复删除同一 pk 返回 0 | data=0 | data=0 |
| 34 | PASS | D-删除 | 按条件删除命中 0 行 | data=0 | data=0 code= |
| 35 | PASS | D-删除 | 空 condition 返回 500006 | 业务码 500006 | code=500006 |
| 36 | PASS | D-删除 | 条件含未知字段返回 500006 | 业务码 500006 | code=500006 |
| 37 | PASS | D-删除 | 按条件删除命中 1 行并生效 | data=1 且库中 deleted=1 | data=1 deleted=1 |
| 38 | PASS | E-边界 | condition 语法错误返回 500001 | 业务码 500001 | code=500001 |
| 39 | PASS | E-边界 | orderBy 非法字段返回 500002 | 业务码 500002 | code=500002 |
| 40 | PASS | E-边界 | page=abc 返回 500003 | 业务码 500003 | code=500003 |
| 41 | PASS | E-边界 | GET 不存在的 pk 返回 200 + data=null | 200 且 data=null（当前语义） | code=200 data= |
| 42 | PASS | E-边界 | POST 空对象允许落库(业务允许空数据) | 200 且有 pk（空数据是合法业务输入, 由业务层保证完整性） | code=200 pk=d821a9b2-d8bd-47b2-a5ca-44b2c09532b1 |
| 43 | PASS | E-边界 | PUT 带不存在的 pk 返回 500004 | 业务码 500004 | code=500004 |
| 44 | PASS | G-一致性 | 列表 total 与 count 接口一致 | total=14 | total=14 count=14 |
| 45 | PASS | G-一致性 | 跨表条件(班主任姓名)可用 | 200 无异常 | code=200 exception= |
| 46 | PASS | G-一致性 | 关系排序(班主任姓名)可用 | 200 无异常 | code=200 exception= |
