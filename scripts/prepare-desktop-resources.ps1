# Ресурсы, которые вшиваются в установщик Нова для Windows (desktop/resources/common):
#  - vosk-model-ru — распознавание русской речи без интернета;
#  - nova-voice/<id> — встроенный русский «Голос Нова» (Piper VITS для sherpa-onnx), тот же, что на телефоне.
# Голос нового поколения (Алёна, словарь с ударениями) собирается скриптом scripts/prepare-nova-voice.py.
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$common = "desktop/resources/common"
New-Item -ItemType Directory -Force $common | Out-Null

if (-not (Test-Path "$common/vosk-model-ru/am/final.mdl")) {
  $zip = "$env:RUNNER_TEMP\vosk.zip"
  Invoke-WebRequest "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip" -OutFile $zip
  Expand-Archive $zip -DestinationPath "$env:RUNNER_TEMP\vosk" -Force
  Move-Item "$env:RUNNER_TEMP\vosk\vosk-model-small-ru-0.22" "$common/vosk-model-ru"
}

$voice = "alena"
$target = "$common/nova-voice/$voice"
if (-not (Test-Path "$target/model.onnx") -or -not (Test-Path "$target/tokens.txt")) {
  $env:PYTHONIOENCODING = "utf-8"
  $py = Get-Command python -ErrorAction SilentlyContinue
  if (-not $py) { $py = Get-Command py -ErrorAction SilentlyContinue }
  if (-not $py) { throw "Не найден Python для подготовки голоса $voice" }
  & $py.Source scripts/prepare-nova-voice.py "$target"
  if ($LASTEXITCODE -ne 0) { throw "Не удалось подготовить голос $voice" }
}
Get-ChildItem -Recurse "$target" -Depth 1 | Select-Object -First 10 | ForEach-Object { $_.FullName }
