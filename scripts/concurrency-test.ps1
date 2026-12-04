<#
.SYNOPSIS
    SSM-Template 并发冒烟脚本.

.DESCRIPTION
    对运行中的服务做三类并发验证:
      1. 并发读: GET 列表/详情/计数/schema, 覆盖关系加载
      2. 并发写: POST 创建带子记录的实体, 覆盖一主多从的事务写入
      3. 混合读写: 同一个实体上同时 PATCH 与 GET

    默认会在结束时删除自己创建的测试数据(按名称前缀识别), 失败时也会尽量清理.

.EXAMPLE
    pwsh -File scripts/concurrency-test.ps1
    pwsh -File scripts/concurrency-test.ps1 -BaseUrl http://127.0.0.1:18800 -WriteCount 200 -ReadCount 1000
#>
param(
    [string]$BaseUrl = 'http://127.0.0.1:18800',
    [int]$ReadCount = 600,
    [int]$ReadConcurrency = 100,
    [int]$WriteCount = 100,
    [int]$WriteConcurrency = 50,
    [switch]$SkipWrite
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'HHmmss'
$namePrefix = "压测班$stamp"
$studentPrefix = "压测生$stamp"

function Invoke-Api {
    param([string]$Method, [string]$Path, [string]$Body)
    $req = @{ Uri = "$BaseUrl$Path"; Method = $Method; SkipHttpErrorCheck = $true; TimeoutSec = 60 }
    if ($Body) {
        $req.ContentType = 'application/json'
        $req.Body = [Text.Encoding]::UTF8.GetBytes($Body)
    }
    return Invoke-WebRequest @req
}

function Write-Stats {
    param([string]$Title, $Results)
    $ok = @($Results | Where-Object { $_.Status -eq 200 })
    $failed = @($Results | Where-Object { $_.Status -ne 200 })
    $ms = @($ok | ForEach-Object { $_.Ms } | Sort-Object)
    Write-Host ""
    Write-Host "== $Title =="
    Write-Host ("请求 {0}, 成功 {1}, 失败 {2}" -f $Results.Count, $ok.Count, $failed.Count)
    if ($ms.Count -gt 0) {
        $p50 = $ms[[Math]::Min($ms.Count - 1, [int][Math]::Floor($ms.Count * 0.50))]
        $p95 = $ms[[Math]::Min($ms.Count - 1, [int][Math]::Floor($ms.Count * 0.95))]
        $p99 = $ms[[Math]::Min($ms.Count - 1, [int][Math]::Floor($ms.Count * 0.99))]
        Write-Host ("耗时 p50={0}ms p95={1}ms p99={2}ms max={3}ms" -f $p50, $p95, $p99, $ms[-1])
    }
    if ($failed.Count -gt 0) {
        $failed | Group-Object Status | ForEach-Object { Write-Host ("  失败状态 {0} x {1}" -f $_.Name, $_.Count) }
    }
    return $failed.Count
}

Write-Host "目标服务: $BaseUrl"

# 预热: 避免把 JIT / 连接池首次初始化算进统计
1..3 | ForEach-Object { Invoke-Api GET '/class?size=1' | Out-Null }

# ---------- 1. 并发读 ----------
$paths = @(
    '/class?size=10&relations=students,teachers,info,adviser',
    '/class/c1?relations=students,teachers,info,adviser',
    '/teacher?size=10&relations=classes',
    '/student?size=10&relations=clazz',
    '/class/count',
    '/class/schema'
)
$sw = [Diagnostics.Stopwatch]::StartNew()
$readResults = 1..$ReadCount | ForEach-Object -Parallel {
    $ps = $using:paths; $bb = $using:BaseUrl; $p = $ps[$_ % $ps.Count]
    $t = [Diagnostics.Stopwatch]::StartNew()
    try {
        $r = Invoke-WebRequest "$bb$p" -SkipHttpErrorCheck -TimeoutSec 30
        $t.Stop()
        [pscustomobject]@{ Status = $r.StatusCode; Ms = $t.ElapsedMilliseconds; Path = $p }
    } catch {
        $t.Stop()
        [pscustomobject]@{ Status = 'EXC'; Ms = $t.ElapsedMilliseconds; Path = $p }
    }
} -ThrottleLimit $ReadConcurrency
$sw.Stop()
$readFail = Write-Stats "并发读 x$ReadCount (并发度 $ReadConcurrency)" $readResults
Write-Host ("总墙钟时间: {0}s" -f [int]$sw.Elapsed.TotalSeconds)

$createdPks = @()
$writeFail = 0
$mixedFail = 0

if (-not $SkipWrite) {
    # ---------- 2. 并发写 ----------
    $writeResults = 1..$WriteCount | ForEach-Object -Parallel {
        $bb = $using:BaseUrl; $i = $_; $np = $using:namePrefix; $sp = $using:studentPrefix
        $body = '{"name":"' + $np + $i + '","nickName":"n' + $i + '","students":[{"name":"' + $sp + $i + '-A"},{"name":"' + $sp + $i + '-B"}]}'
        $t = [Diagnostics.Stopwatch]::StartNew()
        try {
            $r = Invoke-WebRequest "$bb/class" -Method POST -ContentType 'application/json' `
                -Body ([Text.Encoding]::UTF8.GetBytes($body)) -SkipHttpErrorCheck -TimeoutSec 60
            $t.Stop()
            [pscustomobject]@{ Status = $r.StatusCode; Ms = $t.ElapsedMilliseconds; Pk = ($r.Content | ConvertFrom-Json).data.pk }
        } catch {
            $t.Stop()
            [pscustomobject]@{ Status = 'EXC'; Ms = $t.ElapsedMilliseconds; Pk = '' }
        }
    } -ThrottleLimit $WriteConcurrency

    $writeFail = Write-Stats "并发写 x$WriteCount (并发度 $WriteConcurrency)" $writeResults
    $createdPks = @($writeResults | Where-Object { $_.Status -eq 200 -and $_.Pk } | ForEach-Object { $_.Pk })
    Write-Host ("创建成功 {0} 条, 去重后 {1} 个 pk" -f $createdPks.Count, ($createdPks | Sort-Object -Unique).Count)

    # ---------- 3. 混合读写 ----------
    if ($createdPks.Count -gt 0) {
        $targetPk = $createdPks[0]
        $mixedResults = 1..300 | ForEach-Object -Parallel {
            $bb = $using:BaseUrl; $p = $using:targetPk; $i = $_
            $t = [Diagnostics.Stopwatch]::StartNew()
            try {
                if ($_ % 3 -eq 0) {
                    $r = Invoke-WebRequest "$bb/class/$p" -Method PATCH -ContentType 'application/json' `
                        -Body ([Text.Encoding]::UTF8.GetBytes('{"nickName":"m' + $i + '"}')) -SkipHttpErrorCheck -TimeoutSec 30
                    $kind = 'PATCH'
                } else {
                    $r = Invoke-WebRequest "$bb/class/${p}?relations=students,teachers,adviser" -SkipHttpErrorCheck -TimeoutSec 30
                    $kind = 'GET'
                }
                $t.Stop()
                [pscustomobject]@{ Status = $r.StatusCode; Ms = $t.ElapsedMilliseconds; Kind = $kind }
            } catch {
                $t.Stop()
                [pscustomobject]@{ Status = 'EXC'; Ms = $t.ElapsedMilliseconds; Kind = 'ERR' }
            }
        } -ThrottleLimit 80
        $mixedFail = Write-Stats "混合读写 300 次 (同一实体)" $mixedResults
    }
}

# ---------- 清理 ----------
if ($createdPks.Count -gt 0) {
    # 先删学生(按名称前缀), 再删班级, 避免留下孤儿记录
    try {
        $cond = [uri]::EscapeDataString("name like '$studentPrefix%'")
        $students = (Invoke-Api GET "/student?size=200&condition=$cond").Content | ConvertFrom-Json
        foreach ($s in $students.data.list) {
            Invoke-Api DELETE "/student/$($s.pk)" | Out-Null
        }
        Write-Host ("已清理测试学生 {0} 条" -f $students.data.list.Count)
    } catch { Write-Warning "清理学生失败: $($_.Exception.Message)" }

    foreach ($pk in ($createdPks | Sort-Object -Unique)) {
        try { Invoke-Api DELETE "/class/$pk" | Out-Null } catch { }
    }
    Write-Host ("已清理测试班级 {0} 条" -f ($createdPks | Sort-Object -Unique).Count)
}

$totalFail = $readFail + $writeFail + $mixedFail
Write-Host ""
if ($totalFail -eq 0) { Write-Host "结论: 全部请求成功, 未出现 5xx" -ForegroundColor Green }
else { Write-Host "结论: 存在 $totalFail 条失败请求, 请查看服务端日志" -ForegroundColor Red; exit 1 }