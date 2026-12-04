# Build com Maven e execução só com JRE
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN chmod +x mvnw && ./mvnw -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
# Não correr a aplicação como root
RUN useradd --system --uid 10001 mober
USER mober
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
