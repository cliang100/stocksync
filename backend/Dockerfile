FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -q dependency:go-offline
COPY src src
RUN ./mvnw -q -DskipTests package && cp target/stocksync-*.jar app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --no-create-home stocksync
WORKDIR /app
COPY --from=build /app/app.jar .
USER stocksync
EXPOSE 8080
# Fits the heap to the container, which matters on small free-tier instances.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
CMD ["java", "-jar", "app.jar"]
