#!/bin/bash
set -e

# ===== 配置区（Tomcat 11：手动安装，程序目录与实例目录分离）=====
CAT_HOME="/opt/tomcat11"                                    # CATALINA_HOME，只有 bin 和 lib
CAT_BASE="/srv/tomcat11-instance"                           # CATALINA_BASE，webapps/conf/logs/work 在这
CATALINA_CTL="tomcat11"                                     # 启停命令：tomcat11 start|stop
TOMCAT_USER="tomcat11"                                      # 实际跑 tomcat11 的用户，若是 root 就写 root
TOMCAT_PORT="8081"                                          # 端口来自 ${CAT_BASE}/conf/server.xml
WEBAPPS_DIR="${CAT_BASE}/webapps"
WORK_DIR="${CAT_BASE}/work/Catalina/localhost"
LOG_FILE="${CAT_BASE}/logs/catalina.out"
WAR_SRC="app/target/interview-guide.war"
# 上下文名即访问路径：前端 build:test 里的 VITE_API_BASE_URL 指向 :8081/interview-guide，改名两边要一起改
WAR_DEST_NAME="interview-guide.war"
ENV_DIR="/etc/interview-guide"                              # application.yml 导入 ${APP_CONFIG_DIR:/etc/interview-guide}/.env
# ROOT.war 部署在 /，其余 war 名即上下文路径；set -e 下不能用 "[ ... ] &&" 兜底
if [ "${WAR_DEST_NAME}" = "ROOT.war" ]; then CONTEXT_PATH=""; else CONTEXT_PATH="/${WAR_DEST_NAME%.war}"; fi
HEALTH_URL="http://127.0.0.1:${TOMCAT_PORT}${CONTEXT_PATH}/actuator/health"# =======================================================

# 双 Tomcat 共存兜底：只能碰 11 的实例目录，指错了宁可失败也不要动 8080 上的 tomcat10
if [ ! -x "${CAT_HOME}/bin/version.sh" ]; then
  echo "${CAT_HOME}/bin/version.sh 不存在，CAT_HOME 指错了"
  exit 1
fi
if ! command -v "${CATALINA_CTL}" >/dev/null 2>&1; then
  echo "找不到启停命令 ${CATALINA_CTL}，确认 tomcat11 脚本在 PATH 里"
  exit 1
fi
if [ ! -d "${WEBAPPS_DIR}" ]; then
  echo "实例目录 ${WEBAPPS_DIR} 不存在，CAT_BASE 指错了"
  exit 1
fi
if [ ! -f "${ENV_DIR}/.env" ]; then
  echo "缺少 ${ENV_DIR}/.env，先把 .env.example 复制过去填好真实配置"
  exit 1
fi
if [ "$(stat -c '%U' "${ENV_DIR}/.env")" != "${TOMCAT_USER}" ]; then
  echo "${ENV_DIR}/.env 属主不是 ${TOMCAT_USER}，Tomcat 读不到会让所有配置回落默认值"
  exit 1
fi

# Jenkins 用组成员权限即可写实例目录；人工 root 执行时才走 sudo
if [ -w "${WEBAPPS_DIR}" ]; then
  SUDO=""
else
  SUDO="sudo"
fi

echo "===== 0. 目标容器 ====="
# 打到 10.x 说明目录指错了，Boot 4.1 需要 Servlet 6.1（Tomcat 11）
"${CAT_HOME}/bin/version.sh" | grep -E "Server version|JVM Version"

echo "===== 1. 构建 WAR ====="
# Jenkins 已在独立 stage 构建过，置 SKIP_BUILD=1 复用工作区产物
if [ "${SKIP_BUILD:-0}" = "1" ]; then
  echo "SKIP_BUILD=1，使用已构建的 ${WAR_SRC}"
else
  mvn -B -ntp -f app/pom.xml -DskipTests clean package
fi

echo "===== 2. 停止 (${CATALINA_CTL} stop) ====="
${SUDO} ${CATALINA_CTL} stop
sleep 5

echo "===== 3. 清理旧应用 ====="
${SUDO} rm -rf "${WEBAPPS_DIR}/${WAR_DEST_NAME}" "${WEBAPPS_DIR}/${WAR_DEST_NAME%.war}"
${SUDO} rm -rf "${WORK_DIR}/${WAR_DEST_NAME%.war}"

# 早期版本部署在 ROOT，切换上下文后若不清掉，同一套代码会在 / 和 /interview-guide 各跑一份，
# Redis Stream 消费、定时任务全部翻倍。只认我们的产物，别误删 Tomcat 自带的欢迎页。
if [ -f "${WEBAPPS_DIR}/ROOT/WEB-INF/classes/interview/guide/App.class" ] \
   || ( [ -f "${WEBAPPS_DIR}/ROOT.war" ] && cmp -s "${WAR_SRC}" "${WEBAPPS_DIR}/ROOT.war" ); then
  echo "检测到历史 ROOT 部署，一并移除"
  ${SUDO} rm -rf "${WEBAPPS_DIR}/ROOT.war" "${WEBAPPS_DIR}/ROOT" "${WORK_DIR}/ROOT"
fi

echo "===== 4. 拷贝新 war ====="
${SUDO} cp "${WAR_SRC}" "${WEBAPPS_DIR}/${WAR_DEST_NAME}"
if [ -n "${SUDO}" ]; then
  ${SUDO} chown "${TOMCAT_USER}:${TOMCAT_USER}" "${WEBAPPS_DIR}/${WAR_DEST_NAME}"
fi

echo "===== 5. 启动 (${CATALINA_CTL} start) ====="
${SUDO} ${CATALINA_CTL} start

echo "===== 6. 等待健康检查 ====="
for _ in $(seq 1 60); do
  if curl -fsS "${HEALTH_URL}" | grep -q '"status":"UP"'; then
    echo "部署完成，上下文 ${CONTEXT_PATH:-/}，健康检查 ${HEALTH_URL}"
    exit 0
  fi
  sleep 2
done

# tomcat11 的日志落文件，不走 journalctl
echo "启动失败，健康检查地址 ${HEALTH_URL} 未通过，最近日志："
tail -n 150 "${LOG_FILE}" 2>/dev/null || ${SUDO} tail -n 150 "${LOG_FILE}" || true
exit 1
