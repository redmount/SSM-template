# 写接口全量回归（增 / 删 / 改 / 查 + 关系 + 事务 + 错误码）
# 用法: powershell -NoProfile -ExecutionPolicy Bypass -File api_test_write.ps1 [-Base http://localhost:18801]
# 说明: 会真实写库, 结束时把测试数据清干净并核对基线(班级 12 / 中间表 156 / 学生 480)
param([string]$Base = 'http://localhost:18801')

$MYSQL = 'C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe'
function dbq([string]$sql) {
    $o = & $MYSQL --host=localhost --user=ssm '--password=2wsx@WSX' --database=ssm --default-character-set=utf8mb4 -N -B -e $sql 2>$null
    if ($null -eq $o) { return '' }
    return (($o | Out-String).Trim())
}

$script:No = 0
$script:Results = @()

function Case([string]$group, [string]$desc, [string]$method, [string]$url, $body, [scriptblock]$verify) {
    $script:No++
    $code = -1; $json = $null; $raw = ''
    try {
        $params = @{ Uri = ($Base + $url); Method = $method; SkipHttpErrorCheck = $true; TimeoutSec = 60 }
        if ($null -ne $body) {
            $payload = if ($body -is [string]) { $body } else { $body | ConvertTo-Json -Depth 10 -Compress }
            $params.Body = [System.Text.Encoding]::UTF8.GetBytes($payload)
            $params.ContentType = 'application/json; charset=utf-8'
        }
        $r = Invoke-WebRequest @params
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
        No = $script:No; Group = $group; Case = $desc; Request = "$method $url"
        Expect = $expect; Actual = $actual; Pass = $pass
    }
    $mark = if ($pass) { 'PASS' } else { 'FAIL' }
    Write-Host ("[{0,3}] {1,-4} {2} {3}" -f $script:No, $mark, $group, $desc)
    if (-not $pass) {
        Write-Host ("        request: {0} {1}" -f $method, $url)
        Write-Host ("        expect : {0}" -f $expect)
        Write-Host ("        actual : {0}" -f $actual)
    }
}

function Ok($cond, $expect, $actual) { return @{ pass = [bool]$cond; expect = $expect; actual = $actual } }

# ---------- 基线 ----------
$baseClazz = [int](dbq "select count(*) from test_clazz")
$baseRel = [int](dbq "select count(*) from r_test_teacher_t_test_clazz")
$baseStudent = [int](dbq "select count(*) from test_student")
$s001Clazz = (dbq "select clazz_pk from test_student where pk='s001'")
$c01Adviser = (dbq "select adviser_pk from test_clazz where pk='c01'")
Write-Host ("基线: 班级 {0} / 中间表 {1} / 学生 {2} / s001 属于 {3} / c01 班主任 {4}" -f $baseClazz,$baseRel,$baseStudent,$s001Clazz,$c01Adviser)
Write-Host ''

# ======================================================================
# A. 新增
# ======================================================================
$newBody = @{ name = '写测班A'; nickName = 'WA'; detail = 'detail-A' }
$respA = $null
Case 'A-新增' 'POST 新增返回新 pk' 'POST' '/clazz' $newBody {
    param($j, $c, $r)
    $script:respA = $j
    $pk = $j.data.pk
    Ok ($c -eq 200 -and $pk -and $pk.Length -eq 36) '200 且 pk 是 36 位 UUID' ("code=$c pk=$pk")
}
$pkA = $script:respA.data.pk

Case 'A-新增' '响应 _present 含三个提交列' 'GET' "/clazz/$pkA" $null {
    param($j, $c, $r)
    $p = @($j.data._present)
    Ok ($p -contains 'name' -and $p -contains 'nickName' -and $p -contains 'detail') '包含 name/nickName/detail' ($p -join ',')
}

Case 'A-新增' '响应不外泄 created/updated/deleted' 'GET' "/clazz/$pkA" $null {
    param($j, $c, $r)
    $keys = ($j.data.PSObject.Properties.Name) -join ','
    Ok (-not ($keys -match 'created|updated|deleted')) '无系统字段' $keys
}

Case 'A-新增' 'GET 按 pk 取回新增值' 'GET' "/clazz/$pkA" $null {
    param($j, $c, $r)
    Ok ($j.data.name -eq '写测班A' -and $j.data.detail -eq 'detail-A') 'name=写测班A detail=detail-A' ("name=$($j.data.name) detail=$($j.data.detail)")
}

Case 'A-新增' 'POST 带 pk 时强制生成新 pk, 不覆盖原记录' 'POST' '/clazz' @{ pk = 'c01'; name = '恶意覆盖'; nickName = 'X'; detail = 'X' } {
    param($j, $c, $r)
    $newPk = $j.data.pk
    $c01Name = (dbq "select name from test_clazz where pk='c01'")
    Ok ($c -eq 200 -and $newPk -ne 'c01' -and $c01Name -ne '恶意覆盖') '新 pk != c01 且 c01 未被改' ("newPk=$newPk c01=$c01Name")
}
$pkB = $script:respA.data.pk
if ($pkB -eq $pkA) { $pkB = (dbq "select pk from test_clazz where name='恶意覆盖' limit 1") }

Case 'A-新增' 'PUT 不带 pk 等同新增' 'PUT' '/clazz' @{ name = '写测班C'; nickName = 'WC'; detail = 'detail-C' } {
    param($j, $c, $r)
    $script:respC = $j
    Ok ($c -eq 200 -and $j.data.pk) '200 且有 pk' ("code=$c pk=$($j.data.pk)")
}
$pkC = $script:respC.data.pk

# ======================================================================
# B. 更新
# ======================================================================
Case 'B-更新' 'PATCH 只改 name, detail 保持原值' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; name = '写测班A改'; _present = @('name') } {
    param($j, $c, $r)
    $detail = (dbq "select detail from test_clazz where pk='$pkA'")
    $name = (dbq "select name from test_clazz where pk='$pkA'")
    Ok ($c -eq 200 -and $name -eq '写测班A改' -and $detail -eq 'detail-A') "name=写测班A改 detail=detail-A" ("name=$name detail=$detail")
}

Case 'B-更新' 'PATCH 声明列并传 null 时写 null' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; detail = $null; _present = @('detail') } {
    param($j, $c, $r)
    $v = (dbq "select ifnull(detail,'<NULL>') from test_clazz where pk='$pkA'")
    Ok ($c -eq 200 -and $v -eq '<NULL>') 'detail 变成 NULL' "detail=$v"
}

Case 'B-更新' 'PATCH 不带 _present 返回 500005' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; name = 'x' } {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500005) '业务码 500005' ("code=$($j.exception.code)")
}

Case 'B-更新' 'PATCH 空 _present 数组返回 500005' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; name = 'x'; _present = @() } {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500005) '业务码 500005' ("code=$($j.exception.code)")
}

Case 'B-更新' 'PATCH 不存在的 pk 返回 500004' 'PATCH' '/clazz/00000000-0000-0000-0000-000000000000' @{ pk = '00000000-0000-0000-0000-000000000000'; name = 'x'; _present = @('name') } {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500004) '业务码 500004' ("code=$($j.exception.code)")
}

Case 'B-更新' '_present 里塞系统字段 deleted 不应改到库' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; deleted = $true; name = '写测班A改2'; _present = @('name', 'deleted') } {
    param($j, $c, $r)
    $d = (dbq "select deleted from test_clazz where pk='$pkA'")
    Ok ($c -eq 200 -and $d -eq '0') '请求成功且 deleted 仍为 0' ("code=$c deleted=$d")
}

Case 'B-更新' 'PUT 带 pk 与 _present 只改声明列' 'PUT' '/clazz' @{ pk = $pkA; name = '写测班A改3'; nickName = '不该写进去'; _present = @('name') } {
    param($j, $c, $r)
    $n = (dbq "select nick_name from test_clazz where pk='$pkA'")
    Ok ($c -eq 200 -and $n -eq 'WA') 'nickName 仍是 WA' ("nickName=$n")
}

$beforeUpdated = (dbq "select updated from test_clazz where pk='$pkA'")
Start-Sleep -Seconds 2
Case 'B-更新' '更新后 updated 刷新, created 不变' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; nickName = 'WA2'; _present = @('nickName') } {
    param($j, $c, $r)
    $row = (dbq "select concat(created,'|',updated) from test_clazz where pk='$pkA'")
    $parts = $row -split '\|'
    Ok ($c -eq 200 -and $parts[1] -ne $beforeUpdated -and $parts[0] -ne $parts[1]) 'updated 变化且不等于 created' ("before=$beforeUpdated after=$row")
}

# ======================================================================
# C. 关系写入
# ======================================================================
Case 'C-关系' '一对一: 挂班主任 t38' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; adviser = @{ pk = 't38' }; _present = @('adviser') } {
    param($j, $c, $r)
    $v = (dbq "select adviser_pk from test_clazz where pk='$pkA'")
    Ok ($c -eq 200 -and $v -eq 't38') 'adviser_pk=t38' ("adviser_pk=$v")
}

Case 'C-关系' '一对一: 装载回来是 t38' 'GET' "/clazz/$pkA`?relations=adviser" $null {
    param($j, $c, $r)
    Ok ($j.data.adviser.pk -eq 't38') 'adviser.pk=t38' ("adviser.pk=$($j.data.adviser.pk)")
}

Case 'C-关系' '一对一: 换班主任为 t01' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; adviser = @{ pk = 't01' }; _present = @('adviser') } {
    param($j, $c, $r)
    $v = (dbq "select adviser_pk from test_clazz where pk='$pkA'")
    Ok ($c -eq 200 -and $v -eq 't01') 'adviser_pk=t01' ("adviser_pk=$v")
}

$script:teacherBase = [int](dbq "select count(*) from test_teacher")
Case 'C-关系' '一对一: 传 null 解除班主任关系' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; adviser = $null; _present = @('adviser') } {
    param($j, $c, $r)
    $v = (dbq "select ifnull(adviser_pk,'<NULL>') from test_clazz where pk='$pkA'")
    $t = [int](dbq "select count(*) from test_teacher")
    Ok ($c -eq 200 -and $v -eq '<NULL>' -and $t -eq $script:teacherBase) 'adviser_pk=NULL 且没有新增教师行' ("adviser_pk=$v teacher=$t/$($script:teacherBase)")
}

Case 'C-关系' '一对多: 把 s001 转入新班' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; students = @(@{ pk = 's001'; _present = @('clazzPk') }); _present = @('students') } {
    param($j, $c, $r)
    $v = (dbq "select clazz_pk from test_student where pk='s001'")
    Ok ($c -eq 200 -and $v -eq $pkA) "s001 属于 $pkA" ("clazz_pk=$v")
}

Case 'C-关系' '一对多: 装载回来含 s001' 'GET' "/clazz/$pkA`?relations=students" $null {
    param($j, $c, $r)
    $pks = @($j.data.students | ForEach-Object { $_.pk })
    Ok ($pks -contains 's001') 'students 含 s001' ($pks -join ',')
}

Case 'C-关系' '多对多: 挂教师 t38' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; teachers = @(@{ pk = 't38'; _present = @('pk') }); _present = @('teachers') } {
    param($j, $c, $r)
    $n = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA'")
    Ok ($c -eq 200 -and $n -eq '1') '中间表 1 行' ("rows=$n")
}

Case 'C-关系' '多对多: 重复挂同一教师仍只有 1 行' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; teachers = @(@{ pk = 't38'; _present = @('pk') }); _present = @('teachers') } {
    param($j, $c, $r)
    $n = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA'")
    $d1 = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA' and deleted=1")
    Ok ($c -eq 200 -and $n -eq '1' -and $d1 -eq '0') '1 行且无 deleted=1 历史行' ("rows=$n deleted1=$d1")
}

Case 'C-关系' '多对多: 装载回来含 t38' 'GET' "/clazz/$pkA`?relations=teachers" $null {
    param($j, $c, $r)
    $pks = @($j.data.teachers | ForEach-Object { $_.pk })
    Ok ($pks -contains 't38') 'teachers 含 t38' ($pks -join ',')
}

Case 'C-关系' '关系未写进 _present 时不动' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; teachers = @(); _present = @('name') } {
    param($j, $c, $r)
    $n = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA'")
    Ok ($c -eq 200 -and $n -eq '1') '中间表仍 1 行' ("rows=$n")
}

Case 'C-关系' '多对多: 空数组清空关系' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; teachers = @(); _present = @('teachers') } {
    param($j, $c, $r)
    $n = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA'")
    Ok ($c -eq 200 -and $n -eq '0') '中间表 0 行' ("rows=$n")
}

# ======================================================================
# F. 事务: 主表更新 + 子实体失败 -> 必须整体回滚
# ======================================================================
Case 'F-事务' '子实体不存在时主表更新一并回滚' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; name = '不该生效的名字'; students = @(@{ pk = '00000000-0000-0000-0000-000000000000'; _present = @('clazzPk') }); _present = @('name', 'students') } {
    param($j, $c, $r)
    $n = (dbq "select name from test_clazz where pk='$pkA'")
    Ok ($j.exception.code -eq 500004 -and $n -ne '不该生效的名字') '500004 且 name 未变' ("code=$($j.exception.code) name=$n")
}

# ======================================================================
# D. 删除
# ======================================================================
$beforeDelCount = [int](dbq "select count(*) from test_clazz where deleted=0")
Case 'D-删除' '重新挂上 t38 作为级联验证前置' 'PATCH' "/clazz/$pkA" @{ pk = $pkA; teachers = @(@{ pk = 't38'; _present = @('pk') }); _present = @('teachers') } {
    param($j, $c, $r)
    $n = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA'")
    Ok ($c -eq 200 -and $n -eq '1') '中间表 1 行' ("rows=$n")
}

Case 'D-删除' 'DELETE 返回受影响行数 1' 'DELETE' "/clazz/$pkA" $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $j.data -eq 1) 'data=1' ("data=$($j.data)")
}

Case 'D-删除' '主表标记 deleted=1' 'GET' '/clazz/count' $null {
    param($j, $c, $r)
    $d = (dbq "select deleted from test_clazz where pk='$pkA'")
    Ok ($d -eq '1') 'deleted=1' ("deleted=$d")
}

Case 'D-删除' '中间表关系行被物理清掉' 'GET' '/clazz/count' $null {
    param($j, $c, $r)
    $n = (dbq "select count(*) from r_test_teacher_t_test_clazz where clazz_pk='$pkA'")
    Ok ($n -eq '0') '0 行' ("rows=$n")
}

Case 'D-删除' '删除后 GET 按 pk 查不到' 'GET' "/clazz/$pkA" $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $null -eq $j.data) 'data 为 null' ("code=$c data=$($j.data)")
}

Case 'D-删除' '删除后 count 减少 1' 'GET' '/clazz/count' $null {
    param($j, $c, $r)
    Ok ($j.count -eq ($beforeDelCount - 1)) ("count=" + ($beforeDelCount - 1)) ("count=$($j.count)")
}

Case 'D-删除' '重复删除同一 pk 返回 0' 'DELETE' "/clazz/$pkA" $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $j.data -eq 0) 'data=0' ("data=$($j.data)")
}

$condNoMatch = '/clazz?condition=' + [uri]::EscapeDataString("name='不存在的班级名'")
Case 'D-删除' '按条件删除命中 0 行' 'DELETE' $condNoMatch $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $j.data -eq 0) 'data=0' ("data=$($j.data) code=$($j.exception.code)")
}

Case 'D-删除' '空 condition 返回 500006' 'DELETE' '/clazz?condition=' $null {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500006) '业务码 500006' ("code=$($j.exception.code)")
}

$condUnknown = '/clazz?condition=' + [uri]::EscapeDataString('nosuchcol=1')
Case 'D-删除' '条件含未知字段返回 500006' 'DELETE' $condUnknown $null {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500006) '业务码 500006' ("code=$($j.exception.code)")
}

$condDeleteC = '/clazz?condition=' + [uri]::EscapeDataString("name='写测班C'")
Case 'D-删除' '按条件删除命中 1 行并生效' 'DELETE' $condDeleteC $null {
    param($j, $c, $r)
    $d = (dbq "select deleted from test_clazz where pk='$pkC'")
    Ok ($c -eq 200 -and $j.data -eq 1 -and $d -eq '1') 'data=1 且库中 deleted=1' ("data=$($j.data) deleted=$d")
}

# ======================================================================
# E. 边界与错误码
# ======================================================================
$condSyntax = '/clazz?condition=' + [uri]::EscapeDataString('pk =')
Case 'E-边界' 'condition 语法错误返回 500001' 'GET' $condSyntax $null {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500001) '业务码 500001' ("code=$($j.exception.code)")
}

Case 'E-边界' 'orderBy 非法字段返回 500002' 'GET' '/clazz?orderBy=nosuchcol' $null {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500002) '业务码 500002' ("code=$($j.exception.code)")
}

Case 'E-边界' 'page=abc 返回 500003' 'GET' '/clazz?page=abc' $null {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500003) '业务码 500003' ("code=$($j.exception.code)")
}

Case 'E-边界' 'GET 不存在的 pk 返回 200 + data=null' 'GET' '/clazz/00000000-0000-0000-0000-000000000000' $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $null -eq $j.data) '200 且 data=null（当前语义）' ("code=$c data=$($j.data)")
}

Case 'E-边界' 'POST 空对象允许落库(业务允许空数据)' 'POST' '/clazz' @{ } {
    param($j, $c, $r)
    $pk = $j.data.pk
    Ok ($c -eq 200 -and $pk) '200 且有 pk（空数据是合法业务输入, 由业务层保证完整性）' ("code=$c pk=$pk")
}
$pkEmpty = (dbq "select pk from test_clazz where name is null and nick_name is null and deleted=0 limit 1")

Case 'E-边界' 'PUT 带不存在的 pk 返回 500004' 'PUT' '/clazz' @{ pk = '00000000-0000-0000-0000-000000000000'; name = 'x'; _present = @('name') } {
    param($j, $c, $r)
    Ok ($j.exception.code -eq 500004) '业务码 500004' ("code=$($j.exception.code)")
}

# ======================================================================
# G. 读写一致性
# ======================================================================
Case 'G-一致性' '列表 total 与 count 接口一致' 'GET' '/clazz?page=1&size=5' $null {
    param($j, $c, $r)
    $cnt = (Invoke-RestMethod -Uri ($Base + '/clazz/count') -TimeoutSec 30).count
    Ok ($j.data.total -eq $cnt) "total=$cnt" ("total=$($j.data.total) count=$cnt")
}

$condAdviser = '/clazz?condition=' + [uri]::EscapeDataString("adviser.name='张伟'")
Case 'G-一致性' '跨表条件(班主任姓名)可用' 'GET' $condAdviser $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $null -eq $j.exception) '200 无异常' ("code=$c exception=$($j.exception.code)")
}

$orderAdviser = '/clazz?orderBy=' + [uri]::EscapeDataString('adviser.name asc') + '&size=5'
Case 'G-一致性' '关系排序(班主任姓名)可用' 'GET' $orderAdviser $null {
    param($j, $c, $r)
    Ok ($c -eq 200 -and $null -eq $j.exception) '200 无异常' ("code=$c exception=$($j.exception.code)")
}

# ======================================================================
# 清理 + 基线校验
# ======================================================================
Write-Host ''
Write-Host '---------- 清理测试数据 ----------'
if ($script:dirtyTeacherPk) {
    dbq "delete from test_teacher where pk='$($script:dirtyTeacherPk)'" | Out-Null
    Write-Host ("清理: 一对一空对象产生的教师行 " + $script:dirtyTeacherPk)
}
dbq "update test_student set clazz_pk='$s001Clazz' where pk='s001'" | Out-Null
dbq "update test_clazz set adviser_pk='$c01Adviser' where pk='c01'" | Out-Null
dbq "delete from r_test_teacher_t_test_clazz where clazz_pk in (select pk from test_clazz where name like '写测班%' or name like '恶意覆盖%' or name is null)" | Out-Null
dbq "delete from test_clazz where name like '写测班%' or name like '恶意覆盖%' or name is null" | Out-Null

$endClazz = [int](dbq "select count(*) from test_clazz")
$endRel = [int](dbq "select count(*) from r_test_teacher_t_test_clazz")
$endStudent = [int](dbq "select count(*) from test_student")
$s001Now = (dbq "select clazz_pk from test_student where pk='s001'")
Write-Host ("基线还原: 班级 {0}({1}) / 中间表 {2}({3}) / 学生 {4}({5}) / s001->{6}" -f $endClazz,$baseClazz,$endRel,$baseRel,$endStudent,$baseStudent,$s001Now)

# ---------- 汇总 ----------
$pass = ($script:Results | Where-Object { $_.Pass }).Count
$fail = ($script:Results | Where-Object { -not $_.Pass }).Count
Write-Host ''
Write-Host '=============================================================================='
Write-Host ("总计 {0} 条: 通过 {1}, 失败 {2}" -f $script:Results.Count, $pass, $fail)
Write-Host '=============================================================================='
if ($fail -gt 0) {
    Write-Host '失败清单:'
    $script:Results | Where-Object { -not $_.Pass } | ForEach-Object {
        Write-Host ("[{0}] {1} {2} | {3}" -f $_.No, $_.Group, $_.Case, $_.Request)
        Write-Host ("     expect: {0}" -f $_.Expect)
        Write-Host ("     actual: {0}" -f $_.Actual)
    }
}

$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$txt = Join-Path $dir 'api_test_write_report.txt'
$md = Join-Path $dir 'api_test_write_report.md'
$lines = @()
$lines += ("写接口全量回归报告  {0}  服务: {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Base)
$lines += ("总计 {0} 条: 通过 {1}, 失败 {2}" -f $script:Results.Count, $pass, $fail)
$lines += ''
$lines += ("{0,3} | {1,-6} | {2,-8} | {3,-40} | {4}" -f 'No','结果','分组','用例','实际')
foreach ($x in $script:Results) {
    $lines += ("{0,3} | {1,-6} | {2,-8} | {3,-40} | {4}" -f $x.No, $(if($x.Pass){'PASS'}else{'FAIL'}), $x.Group, $x.Case, $x.Actual)
}
$lines | Set-Content -LiteralPath $txt -Encoding UTF8

$mdl = @()
$mdl += "# 写接口全量回归报告"
$mdl += ""
$mdl += ("- 时间: " + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'))
$mdl += ("- 服务: " + $Base)
$mdl += ("- 结果: 总计 {0} 条, 通过 {1}, 失败 {2}" -f $script:Results.Count, $pass, $fail)
$mdl += ""
$mdl += "| No | 结果 | 分组 | 用例 | 期望 | 实际 |"
$mdl += "| --- | --- | --- | --- | --- | --- |"
foreach ($x in $script:Results) {
    $mdl += ("| {0} | {1} | {2} | {3} | {4} | {5} |" -f $x.No, $(if($x.Pass){'PASS'}else{'**FAIL**'}), $x.Group, $x.Case, ($x.Expect -replace '\|','/'), ($x.Actual -replace '\|','/'))
}
$mdl | Set-Content -LiteralPath $md -Encoding UTF8
Write-Host ("报告: " + $txt)
Write-Host ("报告: " + $md)