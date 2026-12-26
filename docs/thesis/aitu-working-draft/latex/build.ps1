$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $taskTectonic = Get-Command tectonic -ErrorAction SilentlyContinue
    if ($taskTectonic) {
        & $taskTectonic.Source --keep-logs memoirthesis.tex
        if ($LASTEXITCODE -ne 0) { throw 'LaTeX build failed. Inspect memoirthesis.log.' }
    } else {
        $taskXeLaTeX = Get-Command xelatex -ErrorAction SilentlyContinue
        if (-not $taskXeLaTeX) { throw 'Use Overleaf with XeLaTeX, or install Tectonic / TeX Live.' }
        1..3 | ForEach-Object {
            & $taskXeLaTeX.Source -interaction=nonstopmode -halt-on-error memoirthesis.tex
            if ($LASTEXITCODE -ne 0) { throw 'LaTeX build failed. Inspect memoirthesis.log.' }
        }
    }
} finally { Pop-Location }
