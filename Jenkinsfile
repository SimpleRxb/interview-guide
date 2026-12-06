// 部署目标：同机 tomcat11（8081，CATALINA_HOME=/opt/tomcat11，CATALINA_BASE=/srv/tomcat11-instance），
// tomcat10（8080）不参与本次流程。本文件必须挂在 Pipeline（流水线）类型的 job 上，
// Maven 项目 / freestyle 类型不会读取它。
// Jenkins 侧前置条件：
//   1. 服务器装好 JDK 21 与 Maven 3.9，并同步修改下方 JAVA_HOME / PATH。
//   2. Jenkins 运行用户（HOME=/var/lib/jenkins）的 ~/.m2/toolchains.xml 必须登记 JDK 21，
//      否则 maven-toolchains-plugin 让构建直接失败。
//   3. /etc/interview-guide/.env 存在且属主是运行 tomcat11 的用户。
//   4. jenkins 用户在 tomcat11 的组里，且对 /srv/tomcat11-instance/{webapps,work,logs} 有写权限，
//      启停命令 tomcat11 需要 sudo 时再单独授权。
pipeline {
  agent any

  options {
    timestamps()
    // 同一时刻两个构建抢着 stop/start tomcat11 会把彼此的应用停掉
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '10'))
    timeout(time: 30, unit: 'MINUTES')
  }

  parameters {
    // 限流相关用例需要真实 Redis，默认跳过，需要时勾选
    booleanParam(name: 'RUN_TESTS', defaultValue: false, description: '部署前先跑 mvn test')
  }

  environment {
    JAVA_HOME = '/usr/lib/jvm/java-21-openjdk'
    PATH = "/usr/lib/jvm/java-21-openjdk/bin:/usr/share/java/maven/bin:${env.PATH}"
    CAT_HOME = '/opt/tomcat11'
    CAT_BASE = '/srv/tomcat11-instance'
    TOMCAT_PORT = '8081'
  }

  stages {
    stage('预检') {
      steps {
        sh '''
          set -e
          java -version
          mvn -version | head -1
          if [ ! -f "$HOME/.m2/toolchains.xml" ]; then
            echo "缺少 $HOME/.m2/toolchains.xml，需为 maven-toolchains-plugin 登记 JDK 21"
            exit 1
          fi
          command -v tomcat11 >/dev/null || { echo "PATH 里没有 tomcat11 启停命令"; exit 1; }
          # 确认目标是 Tomcat 11：Boot 4.1 需要 Servlet 6.1，打进 10.x 起不来
          "${CAT_HOME}/bin/version.sh" | grep -E "Server version|JVM Version"
          test -d "${CAT_BASE}/webapps" || { echo "${CAT_BASE}/webapps 不存在"; exit 1; }
          test -f /etc/interview-guide/.env || { echo "缺少 /etc/interview-guide/.env"; exit 1; }
        '''
      }
    }

    stage('单元测试') {
      when { expression { params.RUN_TESTS } }
      steps { sh 'mvn -B -ntp -f app/pom.xml test' }
    }

    stage('构建 WAR') {
      steps { sh 'mvn -B -ntp -f app/pom.xml -DskipTests clean package' }
    }

    stage('部署到 tomcat11') {
      steps { sh 'SKIP_BUILD=1 bash scripts/deploy-tomcat11.sh' }
    }
  }
}
