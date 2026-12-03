# Per-deploy image for the fast path (deploy/fast-build.sh): our own code on top of the
# cached base. The context is a few MB: the "snapshot-dependencies" and "application"
# layers of the boot jar (project modules + classes), the ingestion code and, for
# genesis-ai, the Layer 1 modules.
ARG BASE
FROM ${BASE}
WORKDIR /app

# One COPY of everything: an empty layer (snapshot-dependencies usually is) makes the
# next COPY fail in ACR with "layer does not exist", so the script merges them first.
COPY app/ ./

EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
