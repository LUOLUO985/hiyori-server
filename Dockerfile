# 在服务器上编译：只需要上传几百 KB 的源码，依赖包由服务器从腾讯云 Maven 镜像下载（国内很快）。
# 从芬兰直传到上海每秒只有约 20KB，所以不再在电脑上打包 33MB 的 jar 再上传。

# ---- 第 1 步：编译 ----
FROM maven:3.9-eclipse-temurin-21 AS build
# 本机测试时可以改用官方源：docker build --build-arg MAVEN_MIRROR=https://repo.maven.apache.org/maven2 .
ARG MAVEN_MIRROR=https://mirrors.cloud.tencent.com/nexus/repository/maven-public/
ENV MAVEN_OPTS="-Xmx384m -XX:+UseSerialGC"
WORKDIR /build
RUN mkdir -p /root/.m2 && printf '<settings><mirrors><mirror><id>m</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>' "$MAVEN_MIRROR" > /root/.m2/settings.xml
# 先只拷 pom.xml 下载依赖：以后只改代码不改依赖时，这一层会直接复用缓存
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests && cp target/hiyori-mall-server-*.jar /build/app.jar

# ---- 第 2 步：运行 ----
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/app.jar app.jar
ENV SPRING_PROFILES_ACTIVE=prod \
    TZ=Europe/Helsinki \
    JAVA_TOOL_OPTIONS="-Xms128m -Xmx384m -XX:MaxMetaspaceSize=160m -Xss512k -XX:+UseSerialGC"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
