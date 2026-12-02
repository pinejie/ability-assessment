@echo off
rem ============================================================================
rem  PushMsgJob 打包脚本（Windows，在泛微应用服务器上跑）
rem
rem  用法：把整个 oa-job 目录拷到 OA 服务器，双击本脚本，或在 cmd 里执行：
rem      build-classbean.cmd
rem
rem  产出：build\com\engine\interfaces\sj\zhongda\job\push\*.class
rem  部署：把 build\com 整个目录覆盖到  d:\WEAVER\ecology\classbean\
rem        然后到 后台 → 定时任务 → 找到 PushMsgJob → 保存（触发重新加载）
rem
rem  为什么要用服务器上的 jar 编译：本类依赖泛微的 RecordSet / Util_Message，
rem  拿别的版本 jar 编译出来的字节码，运行时可能 NoSuchMethodError。
rem ============================================================================

setlocal enabledelayedexpansion

set ECOLOGY=d:\WEAVER\ecology
set SRC=%~dp0src\main\java
set OUT=%~dp0build

if not exist "%ECOLOGY%\WEB-INF\lib" (
    echo [错误] 找不到 %ECOLOGY%\WEB-INF\lib
    echo        请确认泛微装在 %ECOLOGY%，或改本脚本第 20 行的 ECOLOGY 变量
    exit /b 1
)

where javac >nul 2>nul
if errorlevel 1 (
    echo [错误] 找不到 javac，请把 JDK 的 bin 目录加进 PATH
    echo        例如：set PATH=%%PATH%%;C:\Program Files\Java\jdk1.8.0_202\bin
    exit /b 1
)

echo [1/3] 清理 %OUT%
if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%"

echo [2/3] 编译 PushMsgJob.java + CleanTablesCacheUtils.java
rem 通配符展开：javac 支持 -cp "dir\*"
rem 两个源文件一起编：PushMsgJob 依赖 CleanTablesCacheUtils，分开编会「找不到符号」
javac -encoding UTF-8 -nowarn -source 8 -target 8 ^
      -cp "%ECOLOGY%\WEB-INF\lib\*;%ECOLOGY%\WEB-INF\classes" ^
      -d "%OUT%" ^
      "%SRC%\com\engine\rj\common\util\CleanTablesCacheUtils.java" ^
      "%SRC%\com\engine\interfaces\sj\zhongda\job\push\PushMsgJob.java"

if errorlevel 1 (
    echo.
    echo [错误] 编译失败。常见原因：
    echo   1. 少了 cloudstore 包 -^> 报「程序包 com.cloudstore.dev.api.util 不存在」
    echo   2. 少了 commons-lang3 -^> 报「程序包 org.apache.commons.lang3 不存在」
    echo   3. 少了 weaver.monitor.cache -^> 报「程序包 weaver.monitor.cache 不存在」
    echo   4. JDK 版本太低（要 1.8 以上）
    exit /b 1
)

echo.
echo [3/3] 编译成功，产物：
dir /s /b "%OUT%\*.class"

echo.
echo ============================================================
echo  下一步：
echo    1. 确认 BUILD_TAG（在日志里搜 build=）
echo    2. 把 %OUT%\com 覆盖到 %ECOLOGY%\classbean\
echo    3. 后台 → 定时任务 → PushMsgJob → 保存
echo    4. 等一分钟，抓 integration.log 里带 [PushMsgJob] 的行
echo ============================================================

endlocal
