# Node project ccloud deployment Dockerfile template (production runtime)
#
# NpmJsBuild + deploy.node_build_command_pushes_image=true: build-command runs
# `npm ci && npm run build` in the Jenkins shell, then `docker build && docker push`
# with this file (or the control-plane generated equivalent when Dockerfile is absent).
#
# CRITICAL (wjdc incident 2026-07-13):
# - jenkins-jnlp-node installs Node under /tmp/node — ephemeral in K8s pods.
#   Always snapshot to /opt/node and set PATH=/opt/node/bin:...
# - jenkins-jnlp-node ENTRYPOINT is jenkins-agent — clear with ENTRYPOINT [].
# - Vite/React/Vue/Svelte: serve static dist/ with `serve`, NOT `npm run preview`
#   (vite is a devDependency and is omitted from production images).
#
# Usage: copy to project root, adjust port + whether a builder stage is needed.
# See dockerize-node.md in the same directory for the full flow.

FROM registry.gz.cvte.cn/ccloud/jenkins-jnlp-node:18.16.1 AS builder
WORKDIR /app
COPY package*.json ./
RUN if [ -f package-lock.json ]; then npm ci; else npm install --no-audit --no-fund; fi
COPY . .
# [Adjust 1] Keep aligned with build-template --build-command (`npm ci && npm run build`).
RUN npm run build

FROM registry.gz.cvte.cn/ccloud/jenkins-jnlp-node:18.16.1
WORKDIR /app
COPY --from=builder /app/dist ./dist
# [Adjust 2] Install serve to /opt/node (never rely on /tmp/node at runtime).
RUN export PATH=/tmp/node/bin:$PATH && \
    npm install -g serve@14.2.4 && \
    cp -a /tmp/node /opt/node
ENV NODE_ENV=production
ENV PATH=/opt/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
# [Adjust 3] Match the port the app listens on. InsForge Vite SPAs default to 5173.
ENV PORT=5173
EXPOSE 5173
ENTRYPOINT []
# Match prodCmd: `serve -s dist -l 5173`
CMD ["serve", "-s", "dist", "-l", "tcp://0.0.0.0:5173"]
