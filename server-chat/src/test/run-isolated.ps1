param([string]$TestFilter)

$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
$runId = [guid]::NewGuid().ToString('N')
$mysqlId = $null
$redisId = $null
$previousEnvironment = @{}
foreach ($name in @('KIFT_TEST_MYSQL_URL', 'KIFT_TEST_REDIS_PORT', 'KIFT_TEST_INSTANCE')) {
    $previousEnvironment[$name] = [Environment]::GetEnvironmentVariable($name)
}

function Invoke-TestDocker {
    $result = & docker @args
    if ($LASTEXITCODE -ne 0) { throw 'Test Docker command failed.' }
    $result
}

Push-Location $root
try {
    $mysqlId = Invoke-TestDocker run --rm -d --name "kift-$runId-mysql" --label "kift.test=$runId" -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=kift_v4_test -p 127.0.0.1::3306 mysql:8.4
    $redisId = Invoke-TestDocker run --rm -d --name "kift-$runId-redis" --label "kift.test=$runId" -p 127.0.0.1::6379 redis:7.4
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    do {
        & docker exec $mysqlId mysqladmin --protocol=TCP ping --silent 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { break }
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Isolated MySQL did not start.' }
        Start-Sleep -Seconds 1
    } while ($true)

    foreach ($file in @('server-chat/src/test/resources/mysql/v4-base.sql', 'database/v4-chat-step1.sql', 'database/v5-auth-refresh.sql')) {
        Get-Content -Raw -LiteralPath $file | & docker exec -i $mysqlId mysql --default-character-set=utf8mb4 kift_v4_test
        if ($LASTEXITCODE -ne 0) { throw "Test fixture failed: $file" }
    }
    Invoke-TestDocker exec $mysqlId mysql kift_v4_test --execute "CREATE TABLE kift_test_instance (id CHAR(32) PRIMARY KEY); INSERT INTO kift_test_instance VALUES ('$runId');" | Out-Null
    foreach ($database in @(0, 12, 13)) {
        Invoke-TestDocker exec $redisId redis-cli -n $database SET kift:test:instance $runId | Out-Null
    }
    $env:KIFT_TEST_INSTANCE = $runId
    $env:KIFT_TEST_MYSQL_URL = "jdbc:mysql://$(Invoke-TestDocker port $mysqlId '3306/tcp')/kift_v4_test"
    $env:KIFT_TEST_REDIS_PORT = ((Invoke-TestDocker port $redisId '6379/tcp') -split ':')[-1]
    if ($TestFilter) {
        & .\gradlew.bat --offline :server-chat:test --tests $TestFilter
    } else {
        & .\gradlew.bat --offline test
    }
    if ($LASTEXITCODE -ne 0) { throw 'Gradle test failed.' }
} finally {
    foreach ($name in $previousEnvironment.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previousEnvironment[$name])
    }
    foreach ($id in @($redisId, $mysqlId)) {
        if ($id -match '^[a-f0-9]{64}$') {
            $info = & docker inspect $id | ConvertFrom-Json
            $label = $info.Config.Labels.'kift.test'
            if ($LASTEXITCODE -eq 0 -and $label -eq $runId) { & docker stop $id | Out-Null }
        }
    }
    Pop-Location
}
