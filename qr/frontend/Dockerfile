# syntax=docker/dockerfile:1.7
FROM node:20-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci

FROM node:20-alpine AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY --from=deps /app/node_modules ./node_modules
COPY . .
RUN npm run build

FROM node:20-alpine AS runtime
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000 HOSTNAME=0.0.0.0
RUN addgroup --system --gid 10001 foodsave && adduser --system --uid 10001 --ingroup foodsave foodsave
COPY --from=build --chown=foodsave:foodsave /app/public ./public
COPY --from=build --chown=foodsave:foodsave /app/.next/standalone ./
COPY --from=build --chown=foodsave:foodsave /app/.next/static ./.next/static
USER foodsave
EXPOSE 3000
CMD ["node", "server.js"]
