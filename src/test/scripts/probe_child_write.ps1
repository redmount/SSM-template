# 探针: 统计"带子实体列表"的写请求实际发出多少条 SQL、耗时多少
# 用法: pwsh -NoProfile -File probe_child_write.ps1
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:18801/clazz'
$log = (Get-ChildItem "$env:TEMP\t5*_out.txt" | Sort-Object LastWriteTime | Select-Object -Last 1).FullName

function Post-Json([string]$uri, [string]$method, $obj) {
    $json = $obj | ConvertTo-Json -Depth 8 -Compress
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $r = Invoke-RestMethod -Uri $uri -Method $method -Body $bytes -ContentType 'application/json; charset=utf-8'
    $sw.Stop()
    return @{ resp = $r; ms = $sw.Elapsed.TotalMilliseconds }
}

function Count-Sql([int]$before) {
    Start-Sleep -Milliseconds 600
    $lines = Get-Content -LiteralPath $log
    $slice = $lines[$before..($lines.Count - 1)]
    return ($slice | Select-String -Pattern '==>  Preparing').Count
}

function Log-Lines { return (Get-Content -LiteralPath $log).Count }

# --- 场景1: 新增 1 个班 + 3 个学生 ---
$l0 = Log-Lines
$kids = @(1..3 | ForEach-Object { @{ name = "探针学生A$_" } })
$r1 = Post-Json $base 'POST' @{ name = '探针班A'; nickName = '探针A'; students = $kids }
$sql1 = Count-Sql $l0
"场景1 新增班+3学生 : {0:N0} ms, {1} 条 SQL" -f $r1.ms, $sql1
$pkA = $r1.resp.data.pk

# --- 场景2: 新增 1 个班 + 40 个学生 ---
$l1 = Log-Lines
$kids40 = @(1..40 | ForEach-Object { @{ name = "探针学生B$_" } })
$r2 = Post-Json $base 'POST' @{ name = '探针班B'; nickName = '探针B'; students = $kids40 }
$sql2 = Count-Sql $l1
"场景2 新增班+40学生: {0:N0} ms, {1} 条 SQL" -f $r2.ms, $sql2
$pkB = $r2.resp.data.pk

# --- 场景3: 更新该班, 40 个学生原样重挂(都带 pk) ---
$l2 = Log-Lines
$same = @($r2.resp.data.students | ForEach-Object { @{ pk = $_.pk; name = $_.name; _present = @('name') } })
$r3 = Post-Json "$base/$pkB" 'PATCH' @{ pk = $pkB; name = '探针班B改'; _present = @('name', 'students'); students = $same }
$sql3 = Count-Sql $l2
"场景3 更新班+40学生重挂: {0:N0} ms, {1} 条 SQL" -f $r3.ms, $sql3

# --- 场景4: 更新该班, 40 个学生换成 40 个新学生 ---
$l3 = Log-Lines
$new40 = @(1..40 | ForEach-Object { @{ name = "探针学生C$_" } })
$r4 = Post-Json "$base/$pkB" 'PATCH' @{ pk = $pkB; _present = @('name', 'students'); students = $new40 }
$sql4 = Count-Sql $l3
"场景4 更新班+换40个新学生: {0:N0} ms, {1} 条 SQL" -f $r4.ms, $sql4

# --- 场景5: 多对多, 挂 5 个教师 ---
$l4 = Log-Lines
$tch = @(1..5 | ForEach-Object { @{ name = "探针教师$_" } })
$r5 = Post-Json "$base/$pkB" 'PATCH' @{ pk = $pkB; _present = @('name', 'teachers'); teachers = $tch }
$sql5 = Count-Sql $l4
"场景5 多对多挂5教师: {0:N0} ms, {1} 条 SQL" -f $r5.ms, $sql5

# --- 场景5.5: 纯引用重挂(只带 pk, 没有任何业务列) ---
$l5 = Log-Lines
$refOnly = @($r4.resp.data.students | ForEach-Object { @{ pk = $_.pk } })
$r6 = Post-Json "$base/$pkB" 'PATCH' @{ pk = $pkB; _present = @('students'); students = $refOnly }
$sql6 = Count-Sql $l5
"场景6 纯引用重挂40学生: {0:N0} ms, {1} 条 SQL" -f $r6.ms, $sql6

# --- 清理(物理删, 避免留逻辑删行) ---
$myArgs = @('--host=localhost', '--user=ssm', '--password=2wsx@WSX', '--database=ssm', '--default-character-set=utf8mb4', '-N', '-B')
$db = 'C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe'
& $db @myArgs -e "delete from r_test_teacher_t_test_clazz where clazz_pk in ('$pkA','$pkB'); delete from test_student where clazz_pk in ('$pkA','$pkB') or name like '探针%'; delete from test_teacher where name like '探针教师%'; delete from test_clazz where pk in ('$pkA','$pkB');" 2>$null
$c = & $db @myArgs -e "select count(*) from test_clazz where deleted=0; select count(*) from test_student where deleted=0;" 2>$null
"清理后基线: clazz=$($c[0]) student=$($c[1])"