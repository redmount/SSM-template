-- 演示数据补充 (2026-12-04)
-- 只插入, 不删除任何已有数据; 重复执行不会报错, 也不会产生重复行
-- 现有数据: 班级 c1-c3, 教师 t1-t4, 学生 s1/s2/s01, 关系表 6 行
-- 注意: test_teacher / test_student 没有主键或唯一索引, 用 NOT EXISTS 保证可重复执行

-- ---------- 教师 ----------
INSERT INTO test_teacher (pk, name, created, updated)
SELECT v.pk, v.name, NOW(), NOW()
FROM (
    SELECT 't5' AS pk, '李明' AS name
    UNION ALL SELECT 't6',  '王芳'
    UNION ALL SELECT 't7',  '张伟'
    UNION ALL SELECT 't8',  '李娜'
    UNION ALL SELECT 't9',  '刘强'
    UNION ALL SELECT 't10', '陈静'
    UNION ALL SELECT 't11', '赵磊'
    UNION ALL SELECT 't12', '周敏'
) v
WHERE NOT EXISTS (SELECT 1 FROM test_teacher t WHERE t.pk = v.pk);

-- ---------- 班级(c4-c10, 其中 c9 故意不设班主任) ----------
INSERT INTO test_clazz (pk, name, adviser_pk, nick_name, created, updated) VALUES
('c4',  '高一(1)班', 't5',  '高一1', NOW(), NOW()),
('c5',  '高一(2)班', 't6',  '高一2', NOW(), NOW()),
('c6',  '高二(1)班', 't7',  '高二1', NOW(), NOW()),
('c7',  '高二(2)班', 't8',  '高二2', NOW(), NOW()),
('c8',  '高三(1)班', 't9',  '高三1', NOW(), NOW()),
('c9',  '高三(2)班', NULL,  '高三2', NOW(), NOW()),
('c10', '实验班',    't10', '实验',  NOW(), NOW())
ON DUPLICATE KEY UPDATE pk = pk;

-- ---------- 班级信息(一对一, 从表记录 clazz_pk) ----------
INSERT INTO test_clazz_info (pk, clazz_pk, introduction, created, updated) VALUES
('class_info_4',  'c4',  '高一(1)班, 理科方向', NOW(), NOW()),
('class_info_5',  'c5',  '高一(2)班, 文科方向', NOW(), NOW()),
('class_info_6',  'c6',  '高二(1)班, 竞赛班',   NOW(), NOW()),
('class_info_7',  'c7',  '高二(2)班, 平行班',   NOW(), NOW()),
('class_info_8',  'c8',  '高三(1)班, 重点班',   NOW(), NOW()),
('class_info_9',  'c9',  '高三(2)班, 平行班',   NOW(), NOW()),
('class_info_10', 'c10', '实验班, 小班教学',    NOW(), NOW())
ON DUPLICATE KEY UPDATE pk = pk;

-- ---------- 学生(c4-c10 各若干, 另加两个没有班级的学生) ----------
INSERT INTO test_student (pk, name, clazz_pk, created, updated)
SELECT v.pk, v.name, v.clazz_pk, NOW(), NOW()
FROM (
    SELECT 's02' AS pk, '陈晓' AS name, 'c4' AS clazz_pk
    UNION ALL SELECT 's03', '李雷',  'c4'
    UNION ALL SELECT 's04', '韩梅',  'c4'
    UNION ALL SELECT 's05', '王强',  'c5'
    UNION ALL SELECT 's06', '张敏',  'c5'
    UNION ALL SELECT 's07', '刘洋',  'c6'
    UNION ALL SELECT 's08', '李静',  'c6'
    UNION ALL SELECT 's09', '赵鹏',  'c6'
    UNION ALL SELECT 's10', '周婷',  'c7'
    UNION ALL SELECT 's11', '吴昊',  'c7'
    UNION ALL SELECT 's12', '郑爽',  'c8'
    UNION ALL SELECT 's13', '李华',  'c8'
    UNION ALL SELECT 's14', '孙悦',  'c9'
    UNION ALL SELECT 's15', '马飞',  'c9'
    UNION ALL SELECT 's16', '林小雨', 'c10'
    UNION ALL SELECT 's17', '何静',  'c10'
    UNION ALL SELECT 's18', '未分班甲', NULL
    UNION ALL SELECT 's19', '未分班乙', NULL
) v
WHERE NOT EXISTS (SELECT 1 FROM test_student s WHERE s.pk = v.pk);

-- ---------- 教师-班级 关系(带课程描述) ----------
INSERT INTO r_test_teacher_t_test_clazz (pk, teacher_pk, clazz_pk, course, count, created, updated) VALUES
('r-c4-t5',  't5',  'c4',  '语文', 1, NOW(), NOW()),
('r-c4-t9',  't9',  'c4',  '数学', 2, NOW(), NOW()),
('r-c4-t11', 't11', 'c4',  '英语', 3, NOW(), NOW()),
('r-c5-t6',  't6',  'c5',  '语文', 1, NOW(), NOW()),
('r-c5-t7',  't7',  'c5',  '数学', 2, NOW(), NOW()),
('r-c5-t12', 't12', 'c5',  '英语', 3, NOW(), NOW()),
('r-c6-t7',  't7',  'c6',  '语文', 1, NOW(), NOW()),
('r-c6-t5',  't5',  'c6',  '物理', 2, NOW(), NOW()),
('r-c6-t10', 't10', 'c6',  '化学', 3, NOW(), NOW()),
('r-c7-t8',  't8',  'c7',  '语文', 1, NOW(), NOW()),
('r-c7-t9',  't9',  'c7',  '数学', 2, NOW(), NOW()),
('r-c7-t12', 't12', 'c7',  '英语', 3, NOW(), NOW()),
('r-c8-t9',  't9',  'c8',  '语文', 1, NOW(), NOW()),
('r-c8-t6',  't6',  'c8',  '数学', 2, NOW(), NOW()),
('r-c8-t11', 't11', 'c8',  '物理', 3, NOW(), NOW()),
('r-c9-t10', 't10', 'c9',  '语文', 1, NOW(), NOW()),
('r-c9-t8',  't8',  'c9',  '英语', 2, NOW(), NOW()),
('r-c10-t5', 't5',  'c10', '数学', 1, NOW(), NOW()),
('r-c10-t10','t10', 'c10', '语文', 2, NOW(), NOW()),
('r-c10-t11','t11', 'c10', '英语', 3, NOW(), NOW()),
('r-c10-t12','t12', 'c10', '物理', 4, NOW(), NOW())
ON DUPLICATE KEY UPDATE pk = pk;
