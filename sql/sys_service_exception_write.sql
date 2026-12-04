-- 写接口相关异常码 (2026-12-04)
-- 业务异常: HTTP 412, 业务码 1xxxxx 段, 表示"调用方传的东西不对", 需要用户改输入
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100014-0000-0000-000000000004', 100014, '要修改的记录不存在',
        '传入的 pk 在库中没有对应的记录',
        'PUT/PATCH 都是在改已有记录, 传入的 pk 必须对应一条已存在的数据',
        '确认 pk 是否正确; 需要新建请用 POST, 或使用不带 pk 的 PUT', NOW(), NOW());
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100015-0000-0000-000000000005', 100015, '关系不可操作',
        '指定的字段不是可写的关系, 或该关系不支持这个接口',
        '只有声明了 @RelationData 的实体关系支持定点挂载/解除, 关系描述数据不能走关系接口',
        '检查字段名拼写; 关系描述数据请随关系一起提交, 或用 PATCH /{pk}/{relation}/{targetPk} 更新', NOW(), NOW());

-- 技术故障: HTTP 500, 业务码 5xxxxx 段, 表示"服务自己出了问题", 不是请求参数的问题
-- 与业务异常平级, 前端应报警/重试/找运维, 而不是提示用户改输入
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-500001-0000-0000-000000000001', 500001, '数据库操作失败',
        '写入/读取数据库时发生错误, 例如字段超长、约束冲突、连接中断',
        '服务内部出现技术故障, 不是请求参数的问题',
        '稍后重试; 若持续出现, 请把发生时间与请求地址提供给后端排查服务日志', NOW(), NOW());
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-500000-0000-0000-000000000000', 500000, '内部错误',
        '服务出现未预期的内部错误',
        '服务内部出现技术故障, 不是请求参数的问题',
        '稍后重试; 若持续出现, 请把发生时间与请求地址提供给后端排查服务日志', NOW(), NOW());