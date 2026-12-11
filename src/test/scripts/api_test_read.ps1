# 读接口全量回归
# 用法: powershell -NoProfile -ExecutionPolicy Bypass -File api_test_read.ps1 [-Base http://localhost:18801]
param([string]$Base = 'http://localhost:18801')

$MYSQL = 'C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe'
function dbq([string]$sql) {
    $o = & $MYSQL --host=localhost --user=ssm '--password=2wsx@WSX' --database=ssm --default-character-set=utf8mb4 -N -B -e $sql 2>$null
    if ($null -eq $o) { return '' }
    return (($o | Out-String).Trim())
}

$script:No = 0
$script:Results = @()

function Case([string]$group, [string]$desc, [string]$url, [scriptblock]$verify) {
    $script:No++
    $code = -1; $json = $null; $raw = ''
    try {
        $r = Invoke-WebRequest -Uri ($Base + $url) -SkipHttpErrorCheck -TimeoutSec 60
        $code = [int]$r.StatusCode
        $raw = [string]$r.Content
        try { $json = $raw | ConvertFrom-Json } catch { $json = $null }
    } catch {
        $raw = $_.Exception.Message
    }
    $pass = $false; $expect = ''; $actual = ''
    try {
        $res = & $verify $json $code $raw
        $pass = [bool]$res.pass
        $expect = [string]$res.expect
        $actual = [string]$res.actual
    } catch {
        $expect = '断言不抛异常'
        $actual = '断言异常: ' + $_.Exception.Message
    }
    $script:Results += [pscustomobject]@{
        No = $script:No; Group = $group; Case = $desc; Url = $url
        Expect = $expect; Actual = $actual; Pass = $pass
    }
    $mark = if ($pass) { 'PASS' } else { 'FAIL' }
    Write-Host ("[{0,3}] {1,-4} {2} {3}" -f $script:No, $mark, $group, $desc)
    if (-not $pass) { Write-Host ("        url   : {0}" -f $url); Write-Host ("        expect: {0}" -f $expect); Write-Host ("        actual: {0}" -f $actual) }
}

# ---------- 预取基准数据 ----------
# 一律带 deleted=0: 库里的逻辑删行(测试遗留)不该被当成基准数据
$firstClazz = (dbq "select pk from test_clazz where deleted=0 order by name limit 1")
$clazzName = (dbq "select name from test_clazz where pk='$firstClazz' and deleted=0")
$clazzStudentCount = [int](dbq "select count(*) from test_student where clazz_pk='$firstClazz' and deleted=0")
$clazzExamCount = [int](dbq "select count(*) from test_exam where clazz_pk='$firstClazz' and deleted=0")
$clazzTeacherCount = [int](dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$firstClazz'")
$studentPk = (dbq "select pk from test_student where clazz_pk='$firstClazz' and deleted=0 limit 1")
$studentClazzPk = (dbq "select clazz_pk from test_student where pk='$studentPk' and deleted=0")
$studentRecordCount = [int](dbq "select count(*) from test_exam_record where student_pk='$studentPk' and deleted=0")
$teacherPk = (dbq "select teacher_pk from r_test_teacher_t_test_clazz where clazz_pk='$firstClazz' limit 1")
$examPk = (dbq "select pk from test_exam where clazz_pk='$firstClazz' and deleted=0 limit 1")
$examRecordCount = [int](dbq "select count(*) from test_exam_record where exam_pk='$examPk' and deleted=0")
$recordPk = (dbq "select pk from test_exam_record where exam_pk='$examPk' and deleted=0 limit 1")
$recordItemCount = [int](dbq "select count(*) from test_exam_item where record_pk='$recordPk' and deleted=0")
$missingPk = '00000000-0000-0000-0000-000000000000'
$dbAscNames = @((dbq "select name from test_clazz where deleted=0 order by name asc") -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' })
$dbDescNames = @((dbq "select name from test_clazz where deleted=0 order by name desc") -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' })
$dbNickAsc = @((dbq "select pk from test_clazz where deleted=0 order by nick_name asc") -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' })
$dbAdviserAsc = @((dbq "select c.pk from test_clazz c left join test_teacher t on t.pk=c.adviser_pk where c.deleted=0 order by t.name asc") -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' })

Write-Host "基准: 班级=$clazzName($firstClazz) 学生=$clazzStudentCount 考试=$clazzExamCount 教师=$clazzTeacherCount"
Write-Host ''

# ---------- A 组: 列表总数 ----------
$listCases = @(
    @('/testClazz', 'test_clazz', 12), @('/testClazzInfo', 'test_clazz_info', 12),
    @('/testStudent', 'test_student', 480), @('/testTeacher', 'test_teacher', 38),
    @('/testExam', 'test_exam', 36), @('/testExamItem', 'test_exam_item', 12960),
    @('/testExamRecord', 'test_exam_record', 1440),
    @('/rTestTeacherTTestClazz', 'r_test_teacher_t_test_clazz', 156),
    @('/rTestExamTTestTeacher', 'r_test_exam_t_test_teacher', 108),
    @('/clazz', 'test_clazz', 12), @('/student', 'test_student', 480),
    @('/teacher', 'test_teacher', 38), @('/exam', 'test_exam', 36),
    @('/examRecord', 'test_exam_record', 1440)
)
foreach ($c in $listCases) {
    $path = $c[0]; $table = $c[1]; $n = $c[2]
    Case 'A-列表' "$path total=$n" $path {
        param($j, $code, $raw)
        $t = $j.data.total
        @{ pass = ($code -eq 200 -and $t -eq $n); expect = "HTTP 200 且 total=$n"; actual = "HTTP $code, total=$t, list=$($j.data.list.Count) 条" }
    }.GetNewClosure()
}

# ---------- B 组: 分页 ----------
$p1 = (Invoke-WebRequest -Uri "$Base/testStudent?page=1&size=5" -SkipHttpErrorCheck).Content | ConvertFrom-Json
$p1Pks = ($p1.data.list | ForEach-Object { $_.pk }) -join ','

Case 'B-分页' 'page=1&size=5 返回 5 条' '/testStudent?page=1&size=5' {
    param($j, $code, $raw)
    $n = $j.data.list.Count
    @{ pass = ($n -eq 5 -and $j.data.pageNum -eq 1 -and $j.data.pageSize -eq 5); expect = '5 条, pageNum=1, pageSize=5'; actual = "$n 条, pageNum=$($j.data.pageNum), pageSize=$($j.data.pageSize)" }
}
Case 'B-分页' 'page=2&size=5 与第 1 页不重叠' '/testStudent?page=2&size=5' {
    param($j, $code, $raw)
    $pks = ($j.data.list | ForEach-Object { $_.pk })
    $dup = @($pks | Where-Object { $p1Pks -split ',' -contains $_ }).Count
    @{ pass = ($pks.Count -eq 5 -and $dup -eq 0); expect = '5 条且 0 条重复'; actual = "$($pks.Count) 条, 重复 $dup 条" }
}
Case 'B-分页' '末页 page=96&size=5 hasNextPage=false' '/testStudent?page=96&size=5' {
    param($j, $code, $raw)
    @{ pass = ($j.data.hasNextPage -eq $false -and $j.data.list.Count -eq 5); expect = 'hasNextPage=false 且 5 条'; actual = "hasNextPage=$($j.data.hasNextPage), $($j.data.list.Count) 条" }
}
Case 'B-分页' '越界 page=97&size=5 返回空列表' '/testStudent?page=97&size=5' {
    param($j, $code, $raw)
    @{ pass = ($j.data.list.Count -eq 0 -and $j.data.total -eq 480); expect = 'list=0 且 total 仍为 480'; actual = "list=$($j.data.list.Count), total=$($j.data.total)" }
}
Case 'B-分页' 'size=1000 不低于实际总数' '/testClazz?size=1000' {
    param($j, $code, $raw)
    @{ pass = ($j.data.list.Count -eq 12); expect = '12 条(不足一页时全返回)'; actual = "$($j.data.list.Count) 条, pageSize=$($j.data.pageSize)" }
}

# ---------- C 组: keywords ----------
Case 'C-关键字' '/clazz?keywords=高一 命中且全部含关键字' '/clazz?keywords=高一' {
    param($j, $code, $raw)
    $list = $j.data.list
    $bad = @($list | Where-Object { -not ($_.name -like '*高一*' -or $_.nickName -like '*高一*') }).Count
    @{ pass = ($list.Count -gt 0 -and $bad -eq 0); expect = '非空且每项 name/nickName 含“高一”'; actual = "$($list.Count) 条, 不符 $bad 条, total=$($j.data.total)" }
}
Case 'C-关键字' '/student?keywords=史 命中' '/student?keywords=史' {
    param($j, $code, $raw)
    @{ pass = ($j.data.total -gt 0); expect = 'total > 0'; actual = "total=$($j.data.total)" }
}
Case 'C-关键字' 'keywords 无匹配返回空' '/student?keywords=zzz不存在zzz' {
    param($j, $code, $raw)
    @{ pass = ($j.data.total -eq 0 -and $j.data.list.Count -eq 0); expect = 'total=0 且 list 为空'; actual = "total=$($j.data.total), list=$($j.data.list.Count)" }
}

# ---------- D 组: condition ----------
Case 'D-条件' "condition=pk='$firstClazz' 命中 1 条" "/testClazz?condition=pk='$firstClazz'" {
    param($j, $code, $raw)
    @{ pass = ($j.data.total -eq 1 -and $j.data.list[0].pk -eq $firstClazz); expect = 'total=1 且 pk 匹配'; actual = "total=$($j.data.total), pk=$($j.data.list[0].pk)" }
}.GetNewClosure()
Case 'D-条件' 'condition=1=1 全表' '/testClazz?condition=1=1' {
    param($j, $code, $raw)
    @{ pass = ($j.data.total -eq 12); expect = 'total=12'; actual = "total=$($j.data.total)" }
}
Case 'D-条件' '非法 SQL 返回 500001' '/testClazz?condition=pk%20%3D' {
    param($j, $code, $raw)
    @{ pass = ($j.exception.code -eq 500001); expect = '业务码 500001'; actual = "HTTP $code, 业务码 $($j.exception.code)" }
}

# ---------- E 组: orderBy ----------
Case 'E-排序' 'orderBy=name asc 升序' '/testClazz?orderBy=name&size=12' {
    param($j, $code, $raw)
    $names = @($j.data.list | ForEach-Object { $_.name })
    @{ pass = (($names -join '|') -eq ($dbAscNames -join '|')); expect = '与数据库 order by name asc 完全一致'; actual = $names[0] + ' ... ' + $names[-1] }
}
Case 'E-排序' 'orderBy=name desc 降序' '/testClazz?orderBy=name%20desc&size=12' {
    param($j, $code, $raw)
    $names = @($j.data.list | ForEach-Object { $_.name })
    @{ pass = (($names -join '|') -eq ($dbDescNames -join '|')); expect = '与数据库 order by name desc 完全一致'; actual = $names[0] + ' ... ' + $names[-1] }
}
Case 'E-排序' '非法字段返回 500002' '/testClazz?orderBy=no_such_column' {
    param($j, $code, $raw)
    @{ pass = ($j.exception.code -eq 500002); expect = '业务码 500002'; actual = "HTTP $code, 业务码 $($j.exception.code)" }
}
Case 'E-排序' '注入式 orderBy 被拒 500002' '/testClazz?orderBy=name%3Bdrop%20table%20test_clazz' {
    param($j, $code, $raw)
    @{ pass = ($j.exception.code -eq 500002); expect = '业务码 500002'; actual = "HTTP $code, 业务码 $($j.exception.code)" }
}
Case 'E-排序' 'orderBy=nick_name 下划线写法可用' '/testClazz?orderBy=nick_name%20asc&size=12' {
    param($j, $code, $raw)
    $pks = @($j.data.list | ForEach-Object { $_.pk })
    @{ pass = (($pks -join '|') -eq ($dbNickAsc -join '|')); expect = '与数据库 order by nick_name asc 一致'; actual = "$($pks.Count) 条, 首条 $($pks[0])" }
}.GetNewClosure()
Case 'E-排序' 'orderBy=NICK_NAME 大小写不敏感' '/testClazz?orderBy=NICK_NAME%20asc&size=12' {
    param($j, $code, $raw)
    $pks = @($j.data.list | ForEach-Object { $_.pk })
    @{ pass = (($pks -join '|') -eq ($dbNickAsc -join '|')); expect = '与数据库 order by nick_name asc 一致'; actual = "$($pks.Count) 条, 首条 $($pks[0])" }
}.GetNewClosure()
Case 'E-排序' 'orderBy=adviser.name 按班主任姓名排序' '/clazz?orderBy=adviser.name%20asc&size=12' {
    param($j, $code, $raw)
    $pks = @($j.data.list | ForEach-Object { $_.pk })
    @{ pass = (($pks -join '|') -eq ($dbAdviserAsc -join '|')); expect = '与 left join test_teacher 的 t.name asc 一致'; actual = "$($pks.Count) 条, 首条 $($pks[0])" }
}.GetNewClosure()
Case 'E-排序' '一对多排序被拒 500002' '/testClazz?orderBy=students.name' {
    param($j, $code, $raw)
    @{ pass = ($j.exception.code -eq 500002); expect = '业务码 500002(一对多无唯一值)'; actual = "HTTP $code, 业务码 $($j.exception.code)" }
}.GetNewClosure()

# ---------- F 组: 单条 ----------
Case 'F-单条' "GET /testClazz/{pk} 字段正确" "/testClazz/$firstClazz" {
    param($j, $code, $raw)
    @{ pass = ($code -eq 200 -and $j.data.pk -eq $firstClazz -and $j.data.name -eq $clazzName); expect = "pk=$firstClazz, name=$clazzName"; actual = "pk=$($j.data.pk), name=$($j.data.name)" }
}.GetNewClosure()
Case 'F-单条' '不存在的 pk 返回 data=null' "/testClazz/$missingPk" {
    param($j, $code, $raw)
    @{ pass = ($code -eq 200 -and $null -eq $j.data); expect = 'HTTP 200 且 data 为 null'; actual = "HTTP $code, data=$($j.data)" }
}
Case 'F-单条' '业务层 /clazz/{pk} 可读' "/clazz/$firstClazz" {
    param($j, $code, $raw)
    @{ pass = ($code -eq 200 -and $j.data.pk -eq $firstClazz); expect = "pk=$firstClazz"; actual = "HTTP $code, pk=$($j.data.pk)" }
}.GetNewClosure()

# ---------- G 组: relations 单层 ----------
Case 'G-关系' '/student/{pk}?relations=clazz 带出班级' "/student/$studentPk`?relations=clazz" {
    param($j, $code, $raw)
    @{ pass = ($j.data.clazz -ne $null -and $j.data.clazz.pk -eq $studentClazzPk); expect = "clazz.pk=$studentClazzPk"; actual = "clazz.pk=$($j.data.clazz.pk), name=$($j.data.clazz.name)" }
}.GetNewClosure()
Case 'G-关系' '/clazz/{pk}?relations=adviser 带出班主任' "/clazz/$firstClazz`?relations=adviser" {
    param($j, $code, $raw)
    @{ pass = ($null -ne $j.data.adviser); expect = 'adviser 不为 null'; actual = "adviser=$($j.data.adviser.name)" }
}
Case 'G-关系' '/clazz/{pk}?relations=info 带出班级信息' "/clazz/$firstClazz`?relations=info" {
    param($j, $code, $raw)
    @{ pass = ($null -ne $j.data.info -and $null -ne $j.data.info.pk); expect = 'info 非空(clazzPk 因 WRITE_ONLY 不输出)'; actual = "info.pk=$($j.data.info.pk)" }
}.GetNewClosure()
Case 'G-关系' "/clazz/{pk}?relations=students 带出 $clazzStudentCount 名学生" "/clazz/$firstClazz`?relations=students" {
    param($j, $code, $raw)
    @{ pass = ($j.data.students.Count -eq $clazzStudentCount); expect = "$clazzStudentCount 名"; actual = "$($j.data.students.Count) 名" }
}.GetNewClosure()
Case 'G-关系' "/clazz/{pk}?relations=teachers 带出 $clazzTeacherCount 名教师" "/clazz/$firstClazz`?relations=teachers" {
    param($j, $code, $raw)
    @{ pass = ($j.data.teachers.Count -eq $clazzTeacherCount); expect = "$clazzTeacherCount 名"; actual = "$($j.data.teachers.Count) 名" }
}.GetNewClosure()
Case 'G-关系' "/clazz/{pk}?relations=exams 带出 $clazzExamCount 场考试" "/clazz/$firstClazz`?relations=exams" {
    param($j, $code, $raw)
    @{ pass = ($j.data.exams.Count -eq $clazzExamCount); expect = "$clazzExamCount 场"; actual = "$($j.data.exams.Count) 场" }
}.GetNewClosure()
Case 'G-关系' '/teacher/{pk} 未带 token 返回 401' "/teacher/$teacherPk" {
    param($j, $code, $raw)
    @{ pass = ($j.code -eq 401); expect = '业务码 401(该接口有 @Token)'; actual = "HTTP $code, 业务码 $($j.code)" }
}.GetNewClosure()
Case 'G-关系' "/exam/{pk}?relations=teachers 多对多带出教师" "/exam/$examPk`?relations=teachers" {
    param($j, $code, $raw)
    @{ pass = ($j.data.teachers.Count -gt 0); expect = 'teachers 非空'; actual = "$($j.data.teachers.Count) 名教师" }
}.GetNewClosure()
Case 'G-关系' "/student/{pk}?relations=examRecords 带出 $studentRecordCount 条成绩" "/student/$studentPk`?relations=examRecords" {
    param($j, $code, $raw)
    $bad = @($j.data.examRecords | Where-Object { $_.studentPk -ne $studentPk }).Count
    @{ pass = ($j.data.examRecords.Count -eq $studentRecordCount -and $bad -eq 0); expect = "$studentRecordCount 条且都归属该生"; actual = "$($j.data.examRecords.Count) 条, 归属异常 $bad 条" }
}.GetNewClosure()
Case 'G-关系' "/exam/{pk}?relations=records 带出 $examRecordCount 条记录" "/exam/$examPk`?relations=records" {
    param($j, $code, $raw)
    @{ pass = ($j.data.records.Count -eq $examRecordCount); expect = "$examRecordCount 条"; actual = "$($j.data.records.Count) 条" }
}.GetNewClosure()
Case 'G-关系' "/examRecord/{pk}?relations=items 带出 $recordItemCount 个小题" "/examRecord/$recordPk`?relations=items" {
    param($j, $code, $raw)
    @{ pass = ($j.data.items.Count -eq $recordItemCount); expect = "$recordItemCount 个"; actual = "$($j.data.items.Count) 个" }
}.GetNewClosure()

# ---------- L 组: 关系装载走 Service(专项) ----------
# 子实体被装载时必须走它自己的 Service, 而不是直接查 Mapper。
# 判定依据: ClazzModel 的人数/是否大班是在 ClazzServiceImpl.listForRelationLoad 里补的,
# 只要装载结果里有这两个值, 就证明走的是 Service 而不是 Mapper。
Case 'L-装载' '/student/{pk}?relations=clazz 带出班级人数与是否大班' "/student/$studentPk`?relations=clazz" {
    param($j, $code, $raw)
    $c = $j.data.clazz
    $expectBig = ($clazzStudentCount -gt 0)
    @{ pass = ($c.studentsCount -eq $clazzStudentCount -and $c.isBig -eq $expectBig); expect = "studentsCount=$clazzStudentCount, isBig=$expectBig"; actual = "studentsCount=$($c.studentsCount), isBig=$($c.isBig)" }
}.GetNewClosure()
Case 'L-装载' '/exam/{pk}?relations=clazz 同样补派生字段' "/exam/$examPk`?relations=clazz" {
    param($j, $code, $raw)
    $c = $j.data.clazz
    $expectBig = ($clazzStudentCount -gt 0)
    @{ pass = ($c.studentsCount -eq $clazzStudentCount -and $c.isBig -eq $expectBig); expect = "studentsCount=$clazzStudentCount, isBig=$expectBig"; actual = "studentsCount=$($c.studentsCount), isBig=$($c.isBig)" }
}.GetNewClosure()
Case 'L-装载' '/clazz/{pk}?relations=students 子实体仍带 _present' "/clazz/$firstClazz`?relations=students" {
    param($j, $code, $raw)
    $noPresent = @($j.data.students | Where-Object { $null -eq $_._present }).Count
    @{ pass = ($j.data.students.Count -eq $clazzStudentCount -and $noPresent -eq 0); expect = "$clazzStudentCount 名学生都带 _present"; actual = "$($j.data.students.Count) 名学生, 缺 _present 的 $noPresent 名" }
}.GetNewClosure()
Case 'L-装载' '/clazz/{pk}?relations=adviser.clazzes 二层班级也补人数' "/clazz/$firstClazz`?relations=adviser.clazzes" {
    param($j, $code, $raw)
    $list = @($j.data.adviser.clazzes)
    $withCount = @($list | Where-Object { $null -ne $_.studentsCount -and $_.studentsCount -gt 0 }).Count
    @{ pass = ($list.Count -gt 0 -and $withCount -eq $list.Count); expect = '每个二层班级都带 studentsCount'; actual = "$($list.Count) 个班级, 带出人数 $withCount 个" }
}.GetNewClosure()

# ---------- H 组: relations 多层 ----------
Case 'H-多层' '/clazz/{pk}?relations=students.examRecords 两层' "/clazz/$firstClazz`?relations=students.examRecords" {
    param($j, $code, $raw)
    $withRel = @($j.data.students | Where-Object { $null -ne $_.examRecords }).Count
    @{ pass = ($j.data.students.Count -eq $clazzStudentCount -and $withRel -eq $clazzStudentCount); expect = "$clazzStudentCount 名学生都带 examRecords"; actual = "$($j.data.students.Count) 名学生, 带出 $withRel 名" }
}.GetNewClosure()
Case 'H-多层' '/clazz/{pk}?relations=students.examRecords.exam 三层' "/clazz/$firstClazz`?relations=students.examRecords.exam" {
    param($j, $code, $raw)
    $recs = @($j.data.students | ForEach-Object { $_.examRecords } | Where-Object { $null -ne $_ })
    $withExam = @($recs | Where-Object { $null -ne $_.exam }).Count
    @{ pass = ($recs.Count -gt 0 -and $withExam -eq $recs.Count); expect = '每条成绩都带 exam'; actual = "$($recs.Count) 条成绩, 带出 exam $withExam 条" }
}.GetNewClosure()
Case 'H-多层' '/clazz/{pk}?relations=teachers.clazzes 多对多再展开' "/clazz/$firstClazz`?relations=teachers.clazzes" {
    param($j, $code, $raw)
    $withRel = @($j.data.teachers | Where-Object { $_.clazzes.Count -gt 0 }).Count
    @{ pass = ($j.data.teachers.Count -eq $clazzTeacherCount -and $withRel -eq $clazzTeacherCount); expect = "每名教师都带出班级列表"; actual = "$($j.data.teachers.Count) 名教师, 带出 $withRel 名" }
}.GetNewClosure()
Case 'H-多层' '/examRecord/{pk}?relations=exam.clazz 反向回溯' "/examRecord/$recordPk`?relations=exam.clazz" {
    param($j, $code, $raw)
    @{ pass = ($j.data.exam.clazz.pk -eq $firstClazz); expect = "exam.clazz.pk=$firstClazz"; actual = "exam.name=$($j.data.exam.name), clazz=$($j.data.exam.clazz.name)" }
}.GetNewClosure()
Case 'H-多层' '/clazz/{pk}?relations=adviser.clazzes 班主任带其全部班级' "/clazz/$firstClazz`?relations=adviser.clazzes" {
    param($j, $code, $raw)
    @{ pass = ($null -ne $j.data.adviser -and $j.data.adviser.clazzes.Count -gt 0); expect = 'adviser.clazzes 非空'; actual = "adviser=$($j.data.adviser.name), $($j.data.adviser.clazzes.Count) 个班级" }
}.GetNewClosure()

# ---------- I 组: count ----------
Case 'I-计数' '/testClazz/count = 12' '/testClazz/count' {
    param($j, $code, $raw)
    @{ pass = ($j.count -eq 12); expect = 'count=12'; actual = "count=$($j.count)" }
}
Case 'I-计数' '/student/count = 480' '/student/count' {
    param($j, $code, $raw)
    @{ pass = ($j.count -eq 480); expect = 'count=480'; actual = "count=$($j.count)" }
}
Case 'I-计数' "count 带条件 = $clazzStudentCount" "/testStudent/count?condition=clazz_pk%3D'$firstClazz'" {
    param($j, $code, $raw)
    @{ pass = ($j.count -eq $clazzStudentCount); expect = "count=$clazzStudentCount"; actual = "count=$($j.count)" }
}.GetNewClosure()

# ---------- J 组: schema ----------
Case 'J-结构' '/testClazz/schema 含 name' '/testClazz/schema' {
    param($j, $code, $raw)
    $keys = @($j.data.PSObject.Properties.Value | ForEach-Object { $_.PSObject.Properties.Name } | ForEach-Object { ($_ -split ' ')[0] })
    @{ pass = ($code -eq 200 -and $keys -contains 'name'); expect = '含 name 字段'; actual = "字段: $($keys -join ',')" }
}
Case 'J-结构' '/student/schema 含 examRecords' '/student/schema' {
    param($j, $code, $raw)
    $keys = @($j.data.PSObject.Properties.Value | ForEach-Object { $_.PSObject.Properties.Name } | ForEach-Object { ($_ -split ' ')[0] })
    @{ pass = ($keys -contains 'examRecords'); expect = '含 examRecords 关系'; actual = "字段: $($keys -join ',')" }
}

# ---------- K 组: 输出约定 ----------
Case 'K-输出' '列表每项都带 _present' '/testClazz?size=5' {
    param($j, $code, $raw)
    $bad = @($j.data.list | Where-Object { $null -eq $_.PSObject.Properties['_present'] }).Count
    @{ pass = ($bad -eq 0); expect = '5 项都有 _present'; actual = "缺 _present 的 $bad 项" }
}
Case 'K-输出' 'created/updated 不外泄' "/testClazz/$firstClazz" {
    param($j, $code, $raw)
    $leak = @($j.data.PSObject.Properties.Name | Where-Object { $_ -in 'created', 'updated' })
    @{ pass = ($leak.Count -eq 0); expect = '响应中无 created/updated'; actual = "泄露字段: $($leak -join ',')" }
}.GetNewClosure()

# ---------- 汇总 ----------
$pass = @($script:Results | Where-Object { $_.Pass }).Count
$fail = $script:Results.Count - $pass
Write-Host ''
Write-Host ('=' * 78)
Write-Host ("总计 {0} 条: 通过 {1}, 失败 {2}" -f $script:Results.Count, $pass, $fail)
Write-Host ('=' * 78)

$outFile = Join-Path $PSScriptRoot 'api_test_read_report.txt'
$lines = @()
$lines += "读接口全量回归  $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  目标 $Base"
$lines += ''
$lines += ('{0,-4} {1,-8} {2,-6} {3}' -f 'No', '分组', '结果', '用例 / 请求')
$lines += ('-' * 110)
foreach ($r in $script:Results) {
    $lines += ('{0,-4} {1,-8} {2,-6} {3}' -f $r.No, $r.Group, $(if ($r.Pass) { 'PASS' } else { 'FAIL' }), $r.Case)
    $lines += ('     URL   : {0}' -f $r.Url)
    $lines += ('     期望  : {0}' -f $r.Expect)
    $lines += ('     实际  : {0}' -f $r.Actual)
}
$lines += ''
$lines += ("总计 {0} 条: 通过 {1}, 失败 {2}" -f $script:Results.Count, $pass, $fail)
$lines | Set-Content -Path $outFile -Encoding UTF8

# ---------- 同时输出 Markdown 版 ----------
$mdFile = Join-Path $PSScriptRoot 'api_test_read_report.md'
$md = @()
$md += '# 读接口全量回归报告'
$md += ''
$md += ("运行时间: {0}　目标: {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Base)
$md += ''
$md += ("**总计 {0} 条，通过 {1} 条，失败 {2} 条。**" -f $script:Results.Count, $pass, $fail)
$md += ''
$stat = @()
foreach ($g in ($script:Results | Group-Object Group)) {
    $gp = @($g.Group | Where-Object { $_.Pass }).Count
    $stat += ("{0} {1}/{2}" -f $g.Name, $gp, $g.Count)
}
$md += ('分组: ' + ($stat -join '　|　'))
$md += ''
$md += '| # | 分组 | 用例 | 请求 | 断言 | 实际 | 结果 |'
$md += '|---|---|---|---|---|---|---|'
foreach ($r in $script:Results) {
    $r1 = $r.Case -replace '\|', '\|'
    $r2 = $r.Expect -replace '\|', '\|'
    $r3 = $r.Actual -replace '\|', '\|'
    $result = if ($r.Pass) { 'PASS' } else { 'FAIL' }
    $md += ('| {0} | {1} | {2} | {3} | {4} | {5} | {6} |' -f $r.No, $r.Group, $r1, $r.Url, $r2, $r3, $result)
}
$md | Set-Content -Path $mdFile -Encoding UTF8

Write-Host "报告: $outFile"
Write-Host "报告: $mdFile"
if ($fail -gt 0) { exit 1 } else { exit 0 }