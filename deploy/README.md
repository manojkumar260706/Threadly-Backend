# Threadly Backend Deployment (EC2 `t4g.micro`, ARM64)

Target architecture:

```
Client -> CloudFront (HTTPS)
            |-- /*     -> S3 (React SPA)
            `-- /api/* -> EC2 Nginx :80 -> Docker Spring Boot 127.0.0.1:8080
```

## 1. Build for `linux/arm64`

Run from the repository root (with Docker Buildx):

```bash
docker buildx build \
  --platform linux/arm64 \
  -t threadly-backend:latest \
  --load \
  .
```

If building on an x86_64 machine and pushing to a registry (e.g., ECR / Docker Hub):

```bash
docker buildx build \
  --platform linux/arm64 \
  -t <registry>/threadly-backend:latest \
  --push \
  .
```

## 2. Prepare environment file on the EC2 host

Copy `.env.example` to `/opt/threadly/.env` and fill in real values (never commit `.env`):

```bash
chmod 600 /opt/threadly/.env
```

## 3. Run the container

```bash
docker run -d \
  --name threadly-backend \
  --restart unless-stopped \
  --env-file /opt/threadly/.env \
  -p 127.0.0.1:8080:8080 \
  --log-driver json-file \
  --log-opt max-size=10m \
  --log-opt max-file=3 \
  threadly-backend:latest
```

The image already sets:
- `JAVA_TOOL_OPTIONS="-Xms128m -Xmx384m -XX:+UseSerialGC"`
- `SPRING_PROFILES_ACTIVE=prod`

Verify locally on the host:

```bash
curl -fsS http://127.0.0.1:8080/api/health
```

## 4. Nginx & CloudFront

1. Copy `deploy/nginx.conf` to `/etc/nginx/conf.d/threadly.conf` (remove any conflicting default server block on port 80), test with `sudo nginx -t`, and reload with `sudo systemctl reload nginx`.
2. **EC2 Security Group**: allow inbound TCP port `80` **only** from the AWS CloudFront managed prefix list (`com.amazonaws.global.cloudfront.origin-facing`). Do not expose port `8080`.
3. **CloudFront `/api/*` behavior**:
   - Origin protocol policy: HTTP only (port 80) to the EC2 origin.
   - Cache policy: `CachingDisabled`.
   - Origin request policy: `AllViewer` (forwards `Host`, `Authorization`, cookies, query strings, and `X-Forwarded-For` so Nginx passes the public `Host` through for OAuth callback URLs).
   - Allowed HTTP methods: `GET, HEAD, OPTIONS, PUT, POST, PATCH, DELETE`.

## 5. OAuth2 Callback URLs

Register these exact redirect URIs with your public HTTPS CloudFront/custom domain:

- **Google**: `https://<your-domain>/api/login/oauth2/code/google`
- **GitHub**: `https://<your-domain>/api/login/oauth2/code/github`
