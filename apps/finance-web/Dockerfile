# finance-web: built from the repository root so the workspace packages (@pms/ui, @pms/api-client) are included.
FROM node:24-alpine AS build
WORKDIR /repo
COPY package.json package-lock.json ./
COPY apps/finance-web/package.json apps/finance-web/
COPY packages/ui/package.json packages/ui/
COPY packages/api-client/package.json packages/api-client/
RUN npm ci
COPY packages packages
COPY apps/finance-web apps/finance-web
ENV NEXT_OUTPUT=standalone NEXT_TELEMETRY_DISABLED=1
RUN npm run build -w @pms/finance-web

FROM node:24-alpine
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000 HOSTNAME=0.0.0.0
RUN adduser -S -u 10001 web
COPY --from=build --chown=web /repo/apps/finance-web/.next/standalone ./
COPY --from=build --chown=web /repo/apps/finance-web/.next/static ./apps/finance-web/.next/static
# Static files (the plant scene, the link-preview image): standalone output doesn't include public/.
COPY --from=build --chown=web /repo/apps/finance-web/public ./apps/finance-web/public
USER web
EXPOSE 3000
CMD ["node", "apps/finance-web/server.js"]
