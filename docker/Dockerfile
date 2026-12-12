# syntax=docker/dockerfile:1
#
# Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.
#
# The dmr-codeplug-generator application image, used by docker/local and docker/prod.
#
# Gradle builds the jar first; this only packages it:
#   ./gradlew bootJar
#   docker build -f docker/Dockerfile -t dmr-codeplug-generator .
# The build context is the repository root. Docker reads docker/Dockerfile.dockerignore,
# which admits nothing but the jar.

# Split the jar into layers, so a code change rebuilds only the small application layer.
FROM eclipse-temurin:25-jre AS layers
WORKDIR /workspace
COPY build/libs/dmr-codeplug-generator.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:25-jre
RUN groupadd --system app && useradd --system --gid app --uid 10001 --no-create-home app \
    && apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /data/uploads /data/artifacts /data/contacts-cache && chown -R app:app /data
WORKDIR /app
COPY --from=layers /workspace/extracted/dependencies/ ./
COPY --from=layers /workspace/extracted/spring-boot-loader/ ./
COPY --from=layers /workspace/extracted/snapshot-dependencies/ ./
COPY --from=layers /workspace/extracted/application/ ./
USER app
# Every setting comes from the environment; see docker/local and docker/prod.
EXPOSE 6480
HEALTHCHECK --interval=30s --timeout=3s --start-period=40s \
  CMD curl -fs http://localhost:6480/actuator/health || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
