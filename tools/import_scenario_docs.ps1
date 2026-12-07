# 场景语料一键导入：把 docs/scenarios 下的制度文档上传到本地知识库
# 用法：pwsh -File tools/import_scenario_docs.ps1 [-BaseUrl http://127.0.0.1:8080] [-Username admin] [-Password admin123]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$Username = 'admin',
    [string]$Password = 'admin123'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$docsDir = Join-Path $root 'docs/scenarios'
if (-not (Test-Path $docsDir)) { throw "未找到语料目录：$docsDir" }

$login = Invoke-RestMethod -Uri "$BaseUrl/api/auth/login" -Method Post -ContentType 'application/json' `
    -Body (@{ username = $Username; password = $Password } | ConvertTo-Json -Compress)
$token = $login.data.token
$headers = @{ Authorization = "Bearer $token" }

$kbs = Invoke-RestMethod -Uri "$BaseUrl/api/kb" -Headers $headers
$kb = $kbs.data | Select-Object -First 1
if (-not $kb) { throw '当前租户没有知识库，请先在页面新建一个' }
Write-Output "目标知识库：$($kb.name) (#$($kb.id))"

$files = Get-ChildItem -Path $docsDir -Filter *.md | Sort-Object Name
foreach ($file in $files) {
    $raw = & curl.exe -s -X POST "$BaseUrl/api/doc/upload" `
        -H "Authorization: Bearer $token" `
        -F "file=@$($file.FullName);type=text/markdown" `
        -F "kbId=$($kb.id)"
    $res = $raw | ConvertFrom-Json
    if ($res.code -eq 0 -or $res.code -eq 200) {
        Write-Output ("  OK  {0} -> doc#{1}" -f $file.Name, $res.data.id)
    } else {
        Write-Output ("  ERR {0} -> {1}" -f $file.Name, $res.message)
    }
    Start-Sleep -Milliseconds 300
}
Write-Output '导入完成，等待解析状态变成 READY 后再验证问答。'
