# syntax=docker/dockerfile:1.7
# Build the VimaSMS API server from the repository root:
#   docker build -t vimasms-server .

FROM node:22-alpine AS deps
WORKDIR /app
COPY server/package.json server/package-lock.json ./
# No production dependency needs a lifecycle script; skipping scripts also
# avoids pulling in mongodb-memory-server's test-only binary download.
RUN npm ci --ignore-scripts

FROM deps AS build
COPY server/tsconfig.json ./
COPY server/src ./src
RUN npm run build

FROM node:22-alpine AS runtime
ENV NODE_ENV=production
WORKDIR /app
COPY server/package.json server/package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts && npm cache clean --force
COPY --from=build /app/dist ./dist
USER node
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD node -e "fetch('http://127.0.0.1:'+(process.env.PORT||3000)+'/api/health').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"
CMD ["node", "dist/server.js"]
