$cp1251 = [System.Text.Encoding]::GetEncoding(1251)
$bytes = [System.IO.File]::ReadAllBytes("C:\Users\User\IdeaProjects\oncraft\i18n\src\main\resources\i18n\messages_ru.properties")
$text = $cp1251.GetString($bytes)
$lines = $text -split "`n"
$newLines = @()

$unavailable = "cli.blueprints_unavailable=РµРµСЃС‚СЂ blueprint-РѕРІ РЅРµРґРѕСЃС‚СѓРїРµРЅ"
$empty = "cli.blueprints_empty=Blueprint-С‹ РЅРµ Р·Р°РіСЂСѓР¶РµРЅС‹"
$title = "cli.blueprints_title=Р—Р°РіСЂСѓР¶РµРЅРѕ blueprint-РѕРІ: {0}"

foreach($line in $lines) {
    if ($line -match '^cli\.blueprints_unavailable=') {
        $newLines += $unavailable
    } elseif ($line -match '^cli\.blueprints_empty=') {
        $newLines += $empty
    } elseif ($line -match '^cli\.blueprints_title=') {
        $newLines += $title
    } else {
        $newLines += $line
    }
}

$newText = $newLines -join "`n"
[System.IO.File]::WriteAllText("C:\Users\User\IdeaProjects\oncraft\i18n\src\main\resources\i18n\messages_ru.properties", $newText, [System.Text.UTF8Encoding]::new($false))
Write-Host "Done"
