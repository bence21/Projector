@echo off
setlocal

REM Set the main directory name
set "mainDirectory=C:\workspace\Projector\Projector\Projector-server\aPublic_folder\update"

REM Set the subdirectory name
set "subDirectory=app"

REM Set the file to copy
set "fileToCopy=C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\Projector.exe"

REM Create the main directory
mkdir "%mainDirectory%"

REM Create the subdirectory inside the main directory
mkdir "%mainDirectory%\%subDirectory%"

REM Copy the file to the subdirectory
copy "%fileToCopy%" "%mainDirectory%"

REM Copy the file to the subdirectory
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\.jpackage.xml" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\Projector.cfg" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\projector-common.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\Projector-Desktop.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\commons-logging-1.3.5.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\fontbox-3.0.6.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\pdfbox-3.0.6.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\pdfbox-io-3.0.6.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\core-3.5.3.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\jackson-annotations-2.13.5.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\jai-imageio-core-1.4.0.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\javase-3.5.3.jar" "%mainDirectory%\%subDirectory%"
copy "C:\workspace\Projector\Projector\projector-desktop\build\jpackage\Projector\app\jcommander-1.82.jar" "%mainDirectory%\%subDirectory%"

echo "Directory and subdirectory created, file copied successfully."

endlocal

powershell Compress-Archive -Path "C:\workspace\Projector\Projector\Projector-server\aPublic_folder\update\*" -DestinationPath "%~dp0projectorUpdate105.zip" -Force

echo "Update tried to create!"

echo "Run this:"
echo `powershell Compress-Archive -Path "C:\workspace\Projector\Projector\Projector-server\aPublic_folder\update\*" -DestinationPath "projectorUpdateX.zip" -Force`
