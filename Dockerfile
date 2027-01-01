FROM eclipse-temurin:25-jdk AS build
WORKDIR /build
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY mvnw pom.xml ./
COPY src/main/ src/main/
RUN sh mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/target/*.jar /app/healthtrack.jar
ENV SPRING_PROFILES_ACTIVE=render
USER 10001:10001
EXPOSE 10000
ENTRYPOINT ["java","-XX:+UseSerialGC","-XX:ActiveProcessorCount=1","-XX:TieredStopAtLevel=1","-Xms48m","-Xmx192m","-Xss512k","-XX:MaxDirectMemorySize=32m","-jar","/app/healthtrack.jar"]
