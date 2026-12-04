-- 2026-12-05: orderBy / conditionRaw 恶意字符串防护引入的业务异常码
INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100019-0000-0000-000000000011', 100019, '排序参数非法',
        'orderBy 只能是实体上存在的字段名',
        'orderBy 会被拼进 SQL 的 order by 子句, 必须限制为字段名, 否则等于开放任意表达式执行',
        '只写字段名, 可带 asc/desc, 多个字段用逗号分隔, 如 "updated desc" 或 "name asc,created desc"', NOW(), NOW());

INSERT INTO sys_service_exception (pk, code, title, message, reason, suggest, created, updated)
VALUES ('exc-100020-0000-0000-000000000012', 100020, '原始条件包含危险内容',
        'conditionRaw 片段命中了注入防护规则',
        '片段里出现了分号、SQL 注释符、反斜杠转义、不闭合的单引号, 或 union / sleep / benchmark / load_file / information_schema / @@ 等典型注入载荷',
        'conditionRaw 只拼接 where 条件(比较、like、in、子查询), 不要带分号、注释和额外语句; 复杂查询请改用结构化 condition', NOW(), NOW());