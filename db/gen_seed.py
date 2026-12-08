#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
生成「某高中」场景的测试数据 → seed_highschool.sql
规模：3 个年级 × 4 个班 = 12 班；每班 40 人 = 480 名学生；38 名教师（13 个科目）；
      每班 3 场考试（月考/期中/期末）= 36 场；成绩记录 1440 条；单科成绩 12960 条。
所有名称都带括号标注所属关系，例如 李洋(高一(1)班班主任)、王欣(高二(3)班学生)。
随机种子固定，反复执行结果一致。
"""
import os
import random
from datetime import datetime, timedelta

random.seed(20261207)
HERE = os.path.dirname(os.path.abspath(__file__))
SQL_PATH = os.path.join(HERE, "seed_highschool.sql")

BASE = datetime(2026, 9, 1, 8, 0, 0)


def ts(minutes):
    return (BASE + timedelta(minutes=minutes)).strftime("%Y-%m-%d %H:%M:%S")


def q(s):
    if s is None:
        return "NULL"
    return "'" + str(s).replace("\\", "\\\\").replace("'", "''") + "'"


# ---------------------------------------------------------------- 姓名池
SURNAMES = list(
    "王李张刘陈杨黄赵吴周徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾肖田董袁潘于蒋蔡余杜叶程苏魏吕丁任沈姚"
    "卢姜崔钟谭陆汪范金石廖贾夏韦付方白邹孟熊秦邱江尹薛闫段雷侯龙史陶黎贺顾毛郝龚邵万钱严覃武戴莫孔向汤"
)
G1 = list("欣洋磊静敏强丽娜军勇艳杰涛明超霞平刚文雨子浩思佳若宇嘉晨书博诗一亦梦皓天雅逸俊国建德永志海春")
G2 = list("轩涵远怡曦懿瑶齐鸣墨凡琪阳宇桐怡佑彤瑜熙英华明强伟刚勇军杰涛磊静敏丽娜霞平")

_used = set()


def gen_names(n):
    out = []
    while len(out) < n:
        if random.random() < 0.25:
            nm = random.choice(SURNAMES) + random.choice(G1)
        else:
            nm = random.choice(SURNAMES) + random.choice(G1) + random.choice(G2)
        if nm in _used:
            continue
        _used.add(nm)
        out.append(nm)
    return out


# ---------------------------------------------------------------- 结构定义
# (科目, 教师数, 满分, 周课时)
SUBJECTS = [
    ("语文", 4, 150, 6),
    ("数学", 4, 150, 6),
    ("英语", 4, 150, 6),
    ("物理", 3, 100, 4),
    ("化学", 3, 100, 4),
    ("生物", 3, 100, 3),
    ("政治", 3, 100, 3),
    ("历史", 3, 100, 3),
    ("地理", 3, 100, 3),
    ("体育", 2, 0, 3),
    ("音乐", 2, 0, 2),
    ("美术", 2, 0, 2),
    ("信息技术", 2, 0, 2),
]
MAIN = [s for s in SUBJECTS if s[2] > 0]           # 计分科目 9 门
MINOR = [s for s in SUBJECTS if s[2] == 0]         # 副科 4 门

CLASSES = [(f"{g}({i})班", g, i)
           for g in ("高一", "高二", "高三") for i in (1, 2, 3, 4)]
PER_CLASS = 40

EXAM_DEFS = [("第一次月考", "2026-09-28 08:00:00"),
             ("期中考试", "2026-11-09 08:00:00"),
             ("期末考试", "2027-01-11 08:00:00")]

ROOM_PREFIX = {"高一": "A", "高二": "B", "高三": "C"}

lines = []
lines.append("-- 某高中测试数据（由 gen_seed.py 生成，勿手工编辑）")
lines.append("SET NAMES utf8mb4;")
lines.append("SET FOREIGN_KEY_CHECKS = 0;")
lines.append("START TRANSACTION;")
for t in ("r_test_exam_t_test_teacher", "r_test_teacher_t_test_clazz", "test_exam_item",
          "test_exam_record", "test_exam", "test_student", "test_teacher",
          "test_clazz_info", "test_clazz", "sys_file", "sys_job_config"):
    lines.append(f"DELETE FROM `{t}`;")


def emit(table, cols, rows, batch=300):
    if not rows:
        return
    collist = ",".join(f"`{c}`" for c in cols)
    for i in range(0, len(rows), batch):
        chunk = rows[i:i + batch]
        lines.append(f"INSERT INTO `{table}` ({collist}) VALUES")
        lines.append(",\n".join("(" + ",".join(r) + ")" for r in chunk) + ";")
    lines.append("")


# ---------------------------------------------------------------- 教师
teacher_names = gen_names(sum(s[1] for s in SUBJECTS))
ti = 0
teachers = []          # (pk, raw_name, subject, [clazz indexes])
for subj, cnt, full, weekly in SUBJECTS:
    for k in range(cnt):
        teachers.append({"pk": f"t{ti + 1:02d}", "raw": teacher_names[ti],
                         "subject": subj, "weekly": weekly, "classes": [], "adviser_of": None})
        ti += 1

by_subject = {}
for t in teachers:
    by_subject.setdefault(t["subject"], []).append(t)

# 每个班每科的任课教师：按班序轮转
class_teachers = {ci: {} for ci in range(len(CLASSES))}
for subj, cnt, full, weekly in SUBJECTS:
    pool = by_subject[subj]
    for ci in range(len(CLASSES)):
        t = pool[ci % len(pool)]
        class_teachers[ci][subj] = t
        t["classes"].append(ci)

# 班主任：优先语文老师，被占则数学老师
for ci in range(len(CLASSES)):
    for cand in ("语文", "数学", "英语", "物理", "化学"):
        t = class_teachers[ci][cand]
        if t["adviser_of"] is None:
            t["adviser_of"] = ci
            break

# 教师名称带上所属关系
t_rows = []
for idx, t in enumerate(teachers):
    if t["adviser_of"] is not None:
        cname = CLASSES[t["adviser_of"]][0]
        label = f"{cname}班主任"
    else:
        cname = CLASSES[t["classes"][0]][0]
        label = f"{cname}{t['subject']}教师"
    t["display"] = f"{t['raw']}({label})"
    t_rows.append([q(t["pk"]), q(t["display"]), q(ts(idx * 3)), q(ts(idx * 3))])

emit("test_teacher", ["pk", "name", "created", "updated"], t_rows)

# ---------------------------------------------------------------- 班级
student_names = gen_names(len(CLASSES) * PER_CLASS)
students = []          # dict
clazz_rows, info_rows = [], []
si = 0
for ci, (cname, grade, num) in enumerate(CLASSES):
    adviser = next(t for t in teachers if t["adviser_of"] == ci)
    room = f"{ROOM_PREFIX[grade]}-{200 + num}"
    clazz_rows.append([
        q(f"c{ci + 1:02d}"), q(cname), q(adviser["pk"]),
        q(ts(ci * 5)), q(ts(ci * 5)),
        q(f"{grade}{num}班"),
        q(f"{cname}，{grade}年级第{num}个班，共{PER_CLASS}人，班主任{adviser['raw']}，"
          f"教室{room}。"),
    ])
    info_rows.append([
        q(f"ci{ci + 1:02d}"), q(f"c{ci + 1:02d}"),
        q(f"{cname}组建于2026年9月，由{PER_CLASS}名学生组成，班主任{adviser['raw']}老师。"
          f"班级学风踏实，{grade}阶段以打牢基础、养成习惯为主。"),
        q(f"教室:{room}; 年级:{grade}; 班主任:{adviser['raw']}; 人数:{PER_CLASS}; "
          f"建班时间:2026-09-01"),
        q(ts(ci * 5 + 1)), q(ts(ci * 5 + 1)),
    ])
    for k in range(PER_CLASS):
        si += 1
        students.append({
            "pk": f"s{si:03d}", "raw": student_names[si - 1], "clazz": ci,
            "display": f"{student_names[si - 1]}({cname}学生)",
            "ability": min(0.97, max(0.42, random.gauss(0.72, 0.09))),
        })

emit("test_clazz", ["pk", "name", "adviser_pk", "updated", "created", "nick_name", "detail"], clazz_rows)
emit("test_clazz_info", ["pk", "clazz_pk", "introduction", "info", "created", "updated"], info_rows)

s_rows = []
for idx, s in enumerate(students):
    s_rows.append([q(s["pk"]), q(s["display"]), q(f"c{s['clazz'] + 1:02d}"),
                   q(ts(idx * 2)), q(ts(idx * 2 + 1))])
emit("test_student", ["pk", "name", "clazz_pk", "updated", "created"], s_rows)

# ---------------------------------------------------------------- 教师-班级关系
tc_rows = []
n = 0
for ci in range(len(CLASSES)):
    for subj, cnt, full, weekly in SUBJECTS:
        t = class_teachers[ci][subj]
        n += 1
        tc_rows.append([q(f"tc{n:03d}"), q(t["pk"]), q(f"c{ci + 1:02d}"),
                        q(subj), str(weekly), q(ts(n * 2)), q(ts(n * 2))])
emit("r_test_teacher_t_test_clazz",
     ["pk", "teacher_pk", "clazz_pk", "name", "count", "created", "updated"], tc_rows)

# ---------------------------------------------------------------- 考试 / 成绩 / 单科
exam_rows, rec_rows, item_rows, et_rows = [], [], [], []
e_no = r_no = i_no = et_no = 0
for ci, (cname, grade, num) in enumerate(CLASSES):
    class_students = [s for s in students if s["clazz"] == ci]
    for ei, (ename, edate) in enumerate(EXAM_DEFS):
        e_no += 1
        exam_pk = f"e{e_no:02d}"
        exam_rows.append([q(exam_pk), q(f"{ename}({cname})"), q(f"c{ci + 1:02d}"),
                          q(edate), q(f"{grade}年级{ename}，{cname}考点"),
                          q(edate), q(edate)])
        # 命题 / 监考 / 阅卷：轮换科目，让更多老师参与考务，便于测试教师侧的考试关系
        paper_subj = ("语文", "数学", "英语")[ei % 3]
        invigil_subj = ("体育", "音乐", "美术", "信息技术")[(ci + ei) % 4]
        mark_subj = ("物理", "化学", "生物", "政治", "历史", "地理")[(ci + ei) % 6]
        for role, subj in (("命题", paper_subj), ("监考", invigil_subj), ("阅卷", mark_subj)):
            et_no += 1
            et_rows.append([q(f"et{et_no:03d}"), q(exam_pk),
                            q(class_teachers[ci][subj]["pk"]), q(role), q(edate), q(edate)])

        scored = []
        for s in class_students:
            r_no += 1
            rec_pk = f"r{r_no:05d}"
            total = 0.0
            for subj, cnt, full, weekly in MAIN:
                i_no += 1
                raw = min(1.0, max(0.25, s["ability"] * random.gauss(1.0, 0.06)))
                sc = round(raw * full, 1)
                total += sc
                item_rows.append([q(f"i{i_no:05d}"), q(rec_pk), q(subj),
                                  str(sc), str(float(full)), q(edate), q(edate)])
            scored.append([rec_pk, s["pk"], round(total, 1), edate])
        scored.sort(key=lambda x: -x[2])
        for rank, (rec_pk, spk, total, edate) in enumerate(scored, 1):
            if rank == 1:
                remark = "班级第1名，发挥稳定"
            elif rank <= 3:
                remark = f"班级前3名（第{rank}名），继续保持"
            elif rank > len(scored) - 3:
                remark = "成绩靠后，建议加强基础训练"
            elif random.random() < 0.3:
                remark = "较上次有进步"
            else:
                remark = None
            rec_rows.append([q(rec_pk), q(exam_pk), q(spk), str(total), str(rank),
                             q(remark), q(edate), q(edate)])

emit("test_exam", ["pk", "name", "clazz_pk", "exam_date", "remark", "updated", "created"], exam_rows)
emit("test_exam_record",
     ["pk", "exam_pk", "student_pk", "total_score", "class_rank", "remark", "updated", "created"], rec_rows)
emit("test_exam_item",
     ["pk", "record_pk", "subject", "score", "full_score", "updated", "created"], item_rows)
emit("r_test_exam_t_test_teacher",
     ["pk", "exam_pk", "teacher_pk", "role", "updated", "created"], et_rows)

lines.append("COMMIT;")
lines.append("")
lines.append(f"-- 统计：班级 {len(clazz_rows)} 个 / 学生 {len(s_rows)} 人 / 教师 {len(t_rows)} 人 / "
             f"班级信息 {len(info_rows)} 条 / 任课关系 {len(tc_rows)} 条 / 考试 {len(exam_rows)} 场 / "
             f"成绩记录 {len(rec_rows)} 条 / 单科成绩 {len(item_rows)} 条 / 考务关系 {len(et_rows)} 条")

with open(SQL_PATH, "w", encoding="utf-8", newline="\n") as f:
    f.write("\n".join(lines) + "\n")

print("written:", SQL_PATH, os.path.getsize(SQL_PATH), "bytes")
print("班级", len(clazz_rows), "学生", len(s_rows), "教师", len(t_rows),
      "任课关系", len(tc_rows), "考试", len(exam_rows),
      "成绩", len(rec_rows), "单科", len(item_rows), "考务", len(et_rows))