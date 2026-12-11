# 读接口全量回归报告

运行时间: 2026-12-11 23:27:30　目标: http://localhost:18801

**总计 63 条，通过 63 条，失败 0 条。**

分组: A-列表 14/14　|　B-分页 5/5　|　C-关键字 3/3　|　D-条件 3/3　|　E-排序 8/8　|　F-单条 3/3　|　G-关系 11/11　|　H-多层 5/5　|　I-计数 3/3　|　J-结构 2/2　|　K-输出 2/2　|　L-装载 4/4

| # | 分组 | 用例 | 请求 | 断言 | 实际 | 结果 |
|---|---|---|---|---|---|---|
| 1 | A-列表 | /testClazz total=12 | /testClazz | HTTP 200 且 total=12 | HTTP 200, total=12, list=10 条 | PASS |
| 2 | A-列表 | /testClazzInfo total=12 | /testClazzInfo | HTTP 200 且 total=12 | HTTP 200, total=12, list=10 条 | PASS |
| 3 | A-列表 | /testStudent total=480 | /testStudent | HTTP 200 且 total=480 | HTTP 200, total=480, list=10 条 | PASS |
| 4 | A-列表 | /testTeacher total=38 | /testTeacher | HTTP 200 且 total=38 | HTTP 200, total=38, list=10 条 | PASS |
| 5 | A-列表 | /testExam total=36 | /testExam | HTTP 200 且 total=36 | HTTP 200, total=36, list=10 条 | PASS |
| 6 | A-列表 | /testExamItem total=12960 | /testExamItem | HTTP 200 且 total=12960 | HTTP 200, total=12960, list=10 条 | PASS |
| 7 | A-列表 | /testExamRecord total=1440 | /testExamRecord | HTTP 200 且 total=1440 | HTTP 200, total=1440, list=10 条 | PASS |
| 8 | A-列表 | /rTestTeacherTTestClazz total=156 | /rTestTeacherTTestClazz | HTTP 200 且 total=156 | HTTP 200, total=156, list=10 条 | PASS |
| 9 | A-列表 | /rTestExamTTestTeacher total=108 | /rTestExamTTestTeacher | HTTP 200 且 total=108 | HTTP 200, total=108, list=10 条 | PASS |
| 10 | A-列表 | /clazz total=12 | /clazz | HTTP 200 且 total=12 | HTTP 200, total=12, list=10 条 | PASS |
| 11 | A-列表 | /student total=480 | /student | HTTP 200 且 total=480 | HTTP 200, total=480, list=10 条 | PASS |
| 12 | A-列表 | /teacher total=38 | /teacher | HTTP 200 且 total=38 | HTTP 200, total=38, list=10 条 | PASS |
| 13 | A-列表 | /exam total=36 | /exam | HTTP 200 且 total=36 | HTTP 200, total=36, list=10 条 | PASS |
| 14 | A-列表 | /examRecord total=1440 | /examRecord | HTTP 200 且 total=1440 | HTTP 200, total=1440, list=10 条 | PASS |
| 15 | B-分页 | page=1&size=5 返回 5 条 | /testStudent?page=1&size=5 | 5 条, pageNum=1, pageSize=5 | 5 条, pageNum=1, pageSize=5 | PASS |
| 16 | B-分页 | page=2&size=5 与第 1 页不重叠 | /testStudent?page=2&size=5 | 5 条且 0 条重复 | 5 条, 重复 0 条 | PASS |
| 17 | B-分页 | 末页 page=96&size=5 hasNextPage=false | /testStudent?page=96&size=5 | hasNextPage=false 且 5 条 | hasNextPage=False, 5 条 | PASS |
| 18 | B-分页 | 越界 page=97&size=5 返回空列表 | /testStudent?page=97&size=5 | list=0 且 total 仍为 480 | list=0, total=480 | PASS |
| 19 | B-分页 | size=1000 不低于实际总数 | /testClazz?size=1000 | 12 条(不足一页时全返回) | 12 条, pageSize=1000 | PASS |
| 20 | C-关键字 | /clazz?keywords=高一 命中且全部含关键字 | /clazz?keywords=高一 | 非空且每项 name/nickName 含“高一” | 4 条, 不符 0 条, total=4 | PASS |
| 21 | C-关键字 | /student?keywords=史 命中 | /student?keywords=史 | total > 0 | total=4 | PASS |
| 22 | C-关键字 | keywords 无匹配返回空 | /student?keywords=zzz不存在zzz | total=0 且 list 为空 | total=0, list=0 | PASS |
| 23 | D-条件 | condition=pk='c01' 命中 1 条 | /testClazz?condition=pk='c01' | total=1 且 pk 匹配 | total=1, pk=c01 | PASS |
| 24 | D-条件 | condition=1=1 全表 | /testClazz?condition=1=1 | total=12 | total=12 | PASS |
| 25 | D-条件 | 非法 SQL 返回 500001 | /testClazz?condition=pk%20%3D | 业务码 500001 | HTTP 500, 业务码 500001 | PASS |
| 26 | E-排序 | orderBy=name asc 升序 | /testClazz?orderBy=name&size=12 | 与数据库 order by name asc 完全一致 | 高一(1)班 ... 高二(4)班 | PASS |
| 27 | E-排序 | orderBy=name desc 降序 | /testClazz?orderBy=name%20desc&size=12 | 与数据库 order by name desc 完全一致 | 高二(4)班 ... 高一(1)班 | PASS |
| 28 | E-排序 | 非法字段返回 500002 | /testClazz?orderBy=no_such_column | 业务码 500002 | HTTP 500, 业务码 500002 | PASS |
| 29 | E-排序 | 注入式 orderBy 被拒 500002 | /testClazz?orderBy=name%3Bdrop%20table%20test_clazz | 业务码 500002 | HTTP 500, 业务码 500002 | PASS |
| 30 | E-排序 | orderBy=nick_name 下划线写法可用 | /testClazz?orderBy=nick_name%20asc&size=12 | 与数据库 order by nick_name asc 一致 | 12 条, 首条 c01 | PASS |
| 31 | E-排序 | orderBy=NICK_NAME 大小写不敏感 | /testClazz?orderBy=NICK_NAME%20asc&size=12 | 与数据库 order by nick_name asc 一致 | 12 条, 首条 c01 | PASS |
| 32 | E-排序 | orderBy=adviser.name 按班主任姓名排序 | /clazz?orderBy=adviser.name%20asc&size=12 | 与 left join test_teacher 的 t.name asc 一致 | 12 条, 首条 c09 | PASS |
| 33 | E-排序 | 一对多排序被拒 500002 | /testClazz?orderBy=students.name | 业务码 500002(一对多无唯一值) | HTTP 500, 业务码 500002 | PASS |
| 34 | F-单条 | GET /testClazz/{pk} 字段正确 | /testClazz/c01 | pk=c01, name=高一(1)班 | pk=c01, name=高一(1)班 | PASS |
| 35 | F-单条 | 不存在的 pk 返回 data=null | /testClazz/00000000-0000-0000-0000-000000000000 | HTTP 200 且 data 为 null | HTTP 200, data= | PASS |
| 36 | F-单条 | 业务层 /clazz/{pk} 可读 | /clazz/c01 | pk=c01 | HTTP 200, pk=c01 | PASS |
| 37 | G-关系 | /student/{pk}?relations=clazz 带出班级 | /student/s001?relations=clazz | clazz.pk=c01 | clazz.pk=c01, name=高一(1)班 | PASS |
| 38 | G-关系 | /clazz/{pk}?relations=adviser 带出班主任 | /clazz/c01?relations=adviser | adviser 不为 null | adviser=朱海墨(高一(1)班班主任) | PASS |
| 39 | G-关系 | /clazz/{pk}?relations=info 带出班级信息 | /clazz/c01?relations=info | info 非空(clazzPk 因 WRITE_ONLY 不输出) | info.pk=ci01 | PASS |
| 40 | G-关系 | /clazz/{pk}?relations=students 带出 40 名学生 | /clazz/c01?relations=students | 40 名 | 40 名 | PASS |
| 41 | G-关系 | /clazz/{pk}?relations=teachers 带出 13 名教师 | /clazz/c01?relations=teachers | 13 名 | 13 名 | PASS |
| 42 | G-关系 | /clazz/{pk}?relations=exams 带出 3 场考试 | /clazz/c01?relations=exams | 3 场 | 3 场 | PASS |
| 43 | G-关系 | /teacher/{pk} 未带 token 返回 401 | /teacher/t01 | 业务码 401(该接口有 @Token) | HTTP 401, 业务码 401 | PASS |
| 44 | G-关系 | /exam/{pk}?relations=teachers 多对多带出教师 | /exam/e01?relations=teachers | teachers 非空 | 3 名教师 | PASS |
| 45 | G-关系 | /student/{pk}?relations=examRecords 带出 3 条成绩 | /student/s001?relations=examRecords | 3 条且都归属该生 | 3 条, 归属异常 0 条 | PASS |
| 46 | G-关系 | /exam/{pk}?relations=records 带出 40 条记录 | /exam/e01?relations=records | 40 条 | 40 条 | PASS |
| 47 | G-关系 | /examRecord/{pk}?relations=items 带出 9 个小题 | /examRecord/r00001?relations=items | 9 个 | 9 个 | PASS |
| 48 | L-装载 | /student/{pk}?relations=clazz 带出班级人数与是否大班 | /student/s001?relations=clazz | studentsCount=40, isBig=True | studentsCount=40, isBig=True | PASS |
| 49 | L-装载 | /exam/{pk}?relations=clazz 同样补派生字段 | /exam/e01?relations=clazz | studentsCount=40, isBig=True | studentsCount=40, isBig=True | PASS |
| 50 | L-装载 | /clazz/{pk}?relations=students 子实体仍带 _present | /clazz/c01?relations=students | 40 名学生都带 _present | 40 名学生, 缺 _present 的 0 名 | PASS |
| 51 | L-装载 | /clazz/{pk}?relations=adviser.clazzes 二层班级也补人数 | /clazz/c01?relations=adviser.clazzes | 每个二层班级都带 studentsCount | 3 个班级, 带出人数 3 个 | PASS |
| 52 | H-多层 | /clazz/{pk}?relations=students.examRecords 两层 | /clazz/c01?relations=students.examRecords | 40 名学生都带 examRecords | 40 名学生, 带出 40 名 | PASS |
| 53 | H-多层 | /clazz/{pk}?relations=students.examRecords.exam 三层 | /clazz/c01?relations=students.examRecords.exam | 每条成绩都带 exam | 120 条成绩, 带出 exam 120 条 | PASS |
| 54 | H-多层 | /clazz/{pk}?relations=teachers.clazzes 多对多再展开 | /clazz/c01?relations=teachers.clazzes | 每名教师都带出班级列表 | 13 名教师, 带出 13 名 | PASS |
| 55 | H-多层 | /examRecord/{pk}?relations=exam.clazz 反向回溯 | /examRecord/r00001?relations=exam.clazz | exam.clazz.pk=c01 | exam.name=第一次月考(高一(1)班), clazz=高一(1)班 | PASS |
| 56 | H-多层 | /clazz/{pk}?relations=adviser.clazzes 班主任带其全部班级 | /clazz/c01?relations=adviser.clazzes | adviser.clazzes 非空 | adviser=朱海墨(高一(1)班班主任), 3 个班级 | PASS |
| 57 | I-计数 | /testClazz/count = 12 | /testClazz/count | count=12 | count=12 | PASS |
| 58 | I-计数 | /student/count = 480 | /student/count | count=480 | count=480 | PASS |
| 59 | I-计数 | count 带条件 = 40 | /testStudent/count?condition=clazz_pk%3D'c01' | count=40 | count=40 | PASS |
| 60 | J-结构 | /testClazz/schema 含 name | /testClazz/schema | 含 name 字段 | 字段: nickName,detail,adviserPk,name | PASS |
| 61 | J-结构 | /student/schema 含 examRecords | /student/schema | 含 examRecords 关系 | 字段: name,examRecords,clazzPk,clazz | PASS |
| 62 | K-输出 | 列表每项都带 _present | /testClazz?size=5 | 5 项都有 _present | 缺 _present 的 0 项 | PASS |
| 63 | K-输出 | created/updated 不外泄 | /testClazz/c01 | 响应中无 created/updated | 泄露字段:  | PASS |
