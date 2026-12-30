# The one backend image (AC-OP1): it serves, migrates and purges. Build from the repository root:
#   docker build -f infrastructure/staging/backend.Dockerfile \
#     --build-arg REVISION=<40-hex commit> --build-arg BUNDLE="$(cat infrastructure/staging/VERSION)" .
# backend.Dockerfile.dockerignore lists the only files the build can see. The Node version equals
# .node-version and the pnpm version equals packageManager (infra:staging:validate checks both).
FROM node:26.15.0-trixie-slim@sha256:d1bc497dd8ceb2b022365a924f667bca16d1cfe64079911ede70f426a8346818 AS base
# Prisma picks its schema engine by the installed OpenSSL, so it is present before any install.
RUN apt-get update \
  && apt-get install -y --no-install-recommends ca-certificates openssl \
  && rm -rf /var/lib/apt/lists/*
WORKDIR /app

FROM base AS manifests
RUN npm install --global pnpm@11.29.1
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml .node-version ./
COPY apps/backend/package.json apps/backend/
COPY packages/contracts/package.json packages/contracts/

FROM manifests AS build
RUN pnpm install --frozen-lockfile
COPY packages/contracts packages/contracts
COPY apps/backend apps/backend
RUN pnpm --dir apps/backend run build

FROM manifests AS production
RUN pnpm install --frozen-lockfile --prod --filter @dayflow/backend

FROM base
ARG REVISION=unknown
ARG BUNDLE=unknown
LABEL org.opencontainers.image.revision=$REVISION io.dayflow.bundle=$BUNDLE
ENV NODE_ENV=production CHECKPOINT_DISABLE=1 HOME=/tmp
# Owned by root and read-only for the runtime user.
COPY --from=production /app/node_modules node_modules
COPY --from=production /app/apps/backend/node_modules apps/backend/node_modules
COPY --from=build /app/apps/backend/dist apps/backend/dist
COPY apps/backend/package.json apps/backend/prisma.config.ts apps/backend/
COPY apps/backend/prisma apps/backend/prisma
WORKDIR /app/apps/backend
USER node
EXPOSE 3000
CMD ["node", "dist/main.js"]
