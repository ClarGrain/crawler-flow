# syntax=docker/dockerfile:1
FROM node:22-alpine AS build
WORKDIR /build
COPY crawler-flow-frontend/package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY crawler-flow-frontend/ ./
RUN npm run build

FROM nginx:1.28-alpine
ENV GF_PUBLIC_SCHEME=http
COPY deploy/nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=build /build/dist/ /usr/share/nginx/html/
EXPOSE 8080
