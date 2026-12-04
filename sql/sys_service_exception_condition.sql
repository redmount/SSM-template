-- 条件查询相关业务异常码 (2026-12-04)
-- 条件解析/关系路径解析失败时抛出的业务异常, 文案从 sys_service_exception 表读取
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100010-0000-0000-000000000001', 100010, '关系路径非法',
        '条件中的关系路径不存在, 或该关系不可再往下展开',
        '路径每一段都必须是模型上声明过 @RelationData 的关系字段, 且该关系对应的DO需要有对应的Model类',
        '请检查字段名拼写, 或确认该关系是否支持继续展开', NOW(), NOW());

INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100011-0000-0000-000000000002', 100011, '关系不支持该运算符',
        '该关系字段不支持当前使用的运算符',
        '关系条件按"先查关联对象, 再回主表IN/NOT IN"实现, 目前只支持 = != like not like in not in',
        '请改用受支持的运算符', NOW(), NOW());

INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100013-0000-0000-000000000003', 100013, '条件语法不支持',
        '条件只支持用 and 连接的简单比较式',
        '不支持 or、括号、函数、子查询等复杂写法, 以避免条件退化成任意SQL',
        '请把条件拆成多个 and 条件, 复杂查询走专门的接口', NOW(), NOW());
