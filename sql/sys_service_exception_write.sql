-- 写接口相关业务异常码 (2026-12-04)
-- PUT(全量修改) 传入的 pk 在库里不存在时抛出的业务异常, HTTP 状态仍是 200, 错误信息在返回体的 exception 里
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100014-0000-0000-000000000004', 100014, '要修改的记录不存在',
        '传入的 pk 在库中没有对应的记录',
        'PUT 是全量修改, 传入的 pk 必须对应一条已存在的记录',
        '确认 pk 是否正确; 需要新建请用 POST, 或使用不带 pk 的 PUT', NOW(), NOW());
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100015-0000-0000-000000000005', 100015, '关系不可操作',
        '指定的字段不是可写的关系, 或该关系不支持这个接口',
        '只有声明了 @RelationData 的实体关系支持定点挂载/解除, 关系描述数据不能走关系接口',
        '检查字段名拼写; 关系描述数据请随关系一起提交, 或用 PATCH /{pk}/{relation}/{targetPk} 更新', NOW(), NOW());
