set "scriptDir=%~dp0"
set "repoDir=%scriptDir%.."
IF NOT EXIST "%repoDir%\dbeaver-common" git clone https://github.com/dbeaver/dbeaver-common.git "%repoDir%\dbeaver-common"
call "%repoDir%\dbeaver-common\mvnw.cmd" clean package -Pproduct-dbeaver-ce,product-dbeaver-eclipse-ce,appstore -T 1C -f "%repoDir%\product\aggregate"
