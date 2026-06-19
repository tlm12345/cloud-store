# ============================================
# 奇文网盘 后端服务 Dockerfile（多阶段构建）
# ============================================

# ---------- Stage 1: Maven 构建 ----------
FROM maven:3.8-openjdk-8 AS build

WORKDIR /app

# 先复制 pom.xml，利用 Docker 缓存层加速构建
COPY pom.xml .
COPY src ./src

# 使用项目自带的 settings.xml（阿里云镜像仓库）
RUN mvn clean install -s src/main/resources/build/settings.xml -DskipTests

# ---------- Stage 2: JRE 运行环境 ----------
FROM openjdk:8-jre-alpine

# 安装 curl 用于健康检查
RUN apk add --no-cache curl tzdata && \
    cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && \
    echo "Asia/Shanghai" > /etc/timezone

WORKDIR /app

# 从构建阶段复制产出物
COPY --from=build /app/release/lib/ /app/lib/
COPY --from=build /app/release/conf/ /app/conf/
COPY --from=build /app/release/static/ /app/static/

# 创建数据存储和日志目录
RUN mkdir -p /data/files /qiwenshare/qiwen-file/log

# 暴露后端端口
EXPOSE 8080

# JVM 参数说明：
#   -Xmx1g -Xms1g   堆内存 1G
#   -Dspring.profiles.active=prod  启用生产配置
#   -cp lib/*:conf   类路径（lib 目录下所有 jar + conf 配置目录）
ENTRYPOINT ["java", \
    "-Xmx1g", "-Xms1g", \
    "-XX:+UseG1GC", \
    "-Dspring.profiles.active=prod", \
    "-cp", "lib/*:conf", \
    "com.qiwenshare.file.FileApplication"]
