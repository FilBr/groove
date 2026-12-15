# Build first: ./gradlew :hub:installDist
FROM eclipse-temurin:21-jre-alpine
LABEL org.opencontainers.image.source="https://github.com/FilBr/groove"
RUN addgroup -S groove && adduser -S -G groove groove && mkdir /data && chown groove:groove /data
COPY build/install/hub /app
USER groove
VOLUME /data
EXPOSE 8090
HEALTHCHECK --interval=60s --timeout=5s CMD wget -qO- http://127.0.0.1:8090/health || exit 1
ENTRYPOINT ["/app/bin/hub"]
