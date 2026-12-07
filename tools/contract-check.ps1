<#
  契约校验：业务系统与 AI 服务各自持有一份共享 DTO（record）。
  本脚本解析两边 model/dto 下 record 的字段名并逐字段比对，
  防止"改了 AI 侧字段忘了同步业务侧"这种只在某个入口才炸的漂移。

  用法：
    pwsh -File tools\contract-check.ps1                只比对，不一致退出码 1
    pwsh -File tools\contract-check.ps1 -UpdateSnapshot 以 AI 服务为基准刷新快照
#>
param(
    [string]$BusinessRoot = (Split-Path $PSScriptRoot -Parent),
    [string]$AiRoot = 'D:\project\ai-kb-service',
    [switch]$UpdateSnapshot
)

function Strip-Annotations([string]$text) {
    $sb = New-Object System.Text.StringBuilder
    $i = 0
    while ($i -lt $text.Length) {
        if ($text[$i] -eq '@') {
            $i++
            while ($i -lt $text.Length -and ($text[$i] -match '[\w\.]')) { $i++ }
            if ($i -lt $text.Length -and $text[$i] -eq '(') {
                $depth = 1; $i++
                while ($i -lt $text.Length -and $depth -gt 0) {
                    if ($text[$i] -eq '(') { $depth++ }
                    elseif ($text[$i] -eq ')') { $depth-- }
                    $i++
                }
            }
        } else {
            [void]$sb.Append($text[$i]); $i++
        }
    }
    return $sb.ToString()
}

function Get-Records([string]$root) {
    $dir = Join-Path $root 'src\main\java\com\example\aikb\model\dto'
    $result = @{}
    if (-not (Test-Path $dir)) { return $result }
    foreach ($file in Get-ChildItem $dir -Filter *.java) {
        $text = [IO.File]::ReadAllText($file.FullName)
        foreach ($m in [regex]::Matches($text, 'public\s+record\s+(\w+)\s*\(')) {
            $name = $m.Groups[1].Value
            $i = $m.Index + $m.Length
            $depth = 1
            $buf = New-Object System.Text.StringBuilder
            while ($i -lt $text.Length -and $depth -gt 0) {
                $ch = $text[$i]
                if ($ch -eq '(') { $depth++ }
                elseif ($ch -eq ')') { $depth--; if ($depth -eq 0) { break } }
                [void]$buf.Append($ch)
                $i++
            }
            $inner = Strip-Annotations $buf.ToString()
            $fields = New-Object System.Collections.Generic.List[string]
            $cur = New-Object System.Text.StringBuilder
            $angle = 0; $paren = 0
            foreach ($c in $inner.ToCharArray()) {
                if ($c -eq '<') { $angle++ }
                elseif ($c -eq '>') { $angle-- }
                elseif ($c -eq '(') { $paren++ }
                elseif ($c -eq ')') { $paren-- }
                if ($c -eq ',' -and $angle -eq 0 -and $paren -eq 0) {
                    $fields.Add($cur.ToString()); [void]$cur.Clear()
                } else { [void]$cur.Append($c) }
            }
            if ($cur.Length -gt 0) { $fields.Add($cur.ToString()) }
            $names = @()
            foreach ($f in $fields) {
                $tokens = ($f.Trim() -split '\s+') | Where-Object { $_ -ne '' }
                if ($tokens.Count -ge 2) { $names += $tokens[-1] }
            }
            $result[$name] = $names
        }
    }
    return $result
}
$bizRecords = Get-Records $BusinessRoot
$aiRecords = Get-Records $AiRoot
$shared = $aiRecords.Keys | Where-Object { $bizRecords.ContainsKey($_) } | Sort-Object

Write-Host "共享 DTO 数量: $($shared.Count)"
$problems = @()
foreach ($name in $shared) {
    $b = ($bizRecords[$name] -join ',')
    $a = ($aiRecords[$name] -join ',')
    if ($b -ne $a) { $problems += "$name`n  业务: $b`n  AI  : $a" }
}

if ($UpdateSnapshot) {
    $snapshot = [ordered]@{}
    foreach ($name in $shared) { $snapshot[$name] = @($aiRecords[$name]) }
    $target = Join-Path $BusinessRoot 'src\test\resources\ai-dto-contract.json'
    New-Item -ItemType Directory -Force -Path (Split-Path $target) | Out-Null
    [IO.File]::WriteAllText($target, ($snapshot | ConvertTo-Json -Depth 5), [Text.UTF8Encoding]::new($false))
    Write-Host "已按 AI 服务刷新快照: $target"
}

if ($problems.Count -gt 0) {
    Write-Host "`n发现 $($problems.Count) 处契约漂移："
    $problems | ForEach-Object { Write-Host " - $_" }
    exit 1
}
Write-Host "契约一致，无漂移"
exit 0