FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src/ src/
COPY data/ data/
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/ledgerguard-1.0.0.jar app.jar
COPY --from=build /app/target/dependency lib
COPY data/ data/
CMD ["java", "-Xmx256m", "-cp", "app.jar:lib/*", "io.ledgerguard.Main"]
