-- 通用业务异常码 (2026-12-05 全量测试补充)
-- 这三个码在代码里早已硬编码使用, 但码表里没有登记, 前端只能看到"未知异常"
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100016-0000-0000-000000000007', 100016, '缺少删除条件',
        '按条件删除时必须提供 condition 或 conditionRaw',
        '不带条件的 DELETE 会把整张表删空, 因此被强制拦截',
        '请补上 condition 或 conditionRaw; 删除单条请用 DELETE /{pk}', NOW(), NOW());

INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100017-0000-0000-000000000008', 100017, '记录不存在',
        '传入的 pk 在库中没有对应的记录',
        '按 pk 查询时目标记录不存在, 或已被删除',
        '确认 pk 是否正确; 列表查询请用 GET /{资源}', NOW(), NOW());

INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100018-0000-0000-000000000009', 100018, '字段不存在',
        '条件或关系参数里引用的字段在实体上不存在',
        '字段名需要与 Model / DO 上的属性名一致(小驼峰), 不是数据库列名',
        '请检查字段名拼写; 可先用 GET /{资源}/schema(dev环境) 查看字段清单', NOW(), NOW());

INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-999902-0000-0000-000000000010', 999902, '历史兼容异常码',
        '该异常码是早期版本遗留, 已由 100016 取代',
        '旧版本按条件删除未带条件时使用过 999902',
        '新代码请使用 100016', NOW(), NOW());