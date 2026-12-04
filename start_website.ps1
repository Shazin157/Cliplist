$PSScriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
Write-Host "Serving ClipList website at http://localhost:3000"
python -m http.server 3000 --directory $PSScriptRoot
