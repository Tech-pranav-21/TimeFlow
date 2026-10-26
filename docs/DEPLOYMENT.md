# TimeFlow Production Deployment Guide

This guide describes how to deploy TimeFlow to production using **GitHub** (source control), **Supabase** (PostgreSQL), **Render** (Spring Boot backend), and **Vercel** (React frontend).

---

## 1. Deployment Architecture & Prerequisites

```
  +------------------+          +------------------+          +------------------+
  |  Frontend (UI)   |  HTTPS   |  Backend (API)   |   JDBC   |  Database (SQL)  |
  |     Vercel       +--------->+     Render       +--------->+     Supabase     |
  | (React 19, Vite) |   CORS   | (Spring Boot 21) |   SSL    | (PostgreSQL 15+) |
  +------------------+          +------------------+          +------------------+
```

### Accounts Required:
1. **GitHub account**: To host the repository.
2. **Supabase account**: For managed PostgreSQL database.
3. **Render account**: For hosting the Spring Boot Web Service.
4. **Vercel account**: For hosting the React SPA.

---

## 2. Phase 1 — GitHub Repository Preparation

Execute these commands from `c:\Users\pranav\Desktop\TimeFlow`:

### Step 1: Initialize Git with `main`
```powershell
git init -b main
```

### Step 2: Confirm Exclusion of Secrets
Verify that Git ignore rules exclude sensitive files:
```powershell
git check-ignore backend/.env
```
*(Expected output: `backend/.env` or `.env`)*.

### Step 3: Stage Safe Project Files & Commit
```powershell
git add .
git status
```
Verify that `backend/.env` is **NOT** listed under staged changes. Then commit:
```powershell
git commit -m "feat: complete TimeFlow production-ready release"
```

### Step 4: Link Remote & Push
Create an empty repository on GitHub (e.g. `TimeFlow`), then run:
```powershell
git remote add origin https://github.com/<your-username>/TimeFlow.git
git push -u origin main
```

---

## 3. Phase 2 — Supabase PostgreSQL Database Setup

1. Log in to [Supabase](https://supabase.com/) and click **New project**.
2. Select an organization, name the project (e.g., `timeflow-db`), and set a strong database password.
3. Select your deployment region (choose the region geographically closest to your Render service, e.g., `us-east-1` or `eu-central-1`).
4. Once provisioned, navigate to **Project Settings** -> **Database**:
   - Locate the **Connection parameters**:
     - **Host**: `db.<project-ref>.supabase.co`
     - **Port**: `5432` (Direct / Session Mode)
     - **Database**: `postgres`
     - **User**: `postgres`
     - **Password**: `<your-db-password>`
5. Construct the JDBC connection URL:
   ```text
   jdbc:postgresql://db.<project-ref>.supabase.co:5432/postgres?sslmode=require
   ```

> [!IMPORTANT]
> **Use Port 5432 (Session Mode / Direct)**: Do NOT use Port 6543 (Transaction Pooler). Flyway migrations require transaction-level advisory locks, which are unsupported in transaction poolers. Furthermore, Spring Boot's internal HikariCP already manages client-side connection pooling.
> Ensure `?sslmode=require` is appended to the JDBC URL.

---

## 4. Phase 3 — Render Backend Deployment

1. Log in to [Render](https://render.com/) and click **New +** -> **Web Service**.
2. Connect your GitHub repository (`TimeFlow`).
3. Configure service settings:
   - **Name**: `timeflow-api`
   - **Region**: Same or closest region to your Supabase database.
   - **Branch**: `main`
   - **Root Directory**: `backend`
   - **Runtime**: `Java`
   - **Build Command**:
     ```bash
     mvn clean package -DskipTests
     ```
   - **Start Command**:
     ```bash
     java -jar target/timeflow-api-1.0.0.jar
     ```
   - **Instance Type**: Free or Starter.
4. Add the following **Environment Variables** in Render Dashboard:

| Variable | Value | Notes |
|---|---|---|
| `DATABASE_URL` | `jdbc:postgresql://db.<ref>.supabase.co:5432/postgres?sslmode=require` | Must start with `jdbc:postgresql://` |
| `DATABASE_USERNAME` | `postgres` | Supabase DB user |
| `DATABASE_PASSWORD` | `<your-db-password>` | Supabase DB password |
| `TIMEFLOW_JWT_SECRET` | `<32+_char_random_secret>` | Secure random key, minimum 32 bytes |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Temporary value; will update after Vercel deploy |
| `TIMEFLOW_TRUSTED_PROXY_HOPS` | `3` | Recommended for Render reverse proxy |
| `ALLOW_DEMO_LOGIN` | `false` | Disabled in production |
| `APP_TIMEZONE` | `Asia/Kolkata` | Application timezone |

5. Click **Create Web Service**.
6. Monitor the deployment log:
   - Check that Maven compiles successfully.
   - Check that Flyway executes migrations `V1` through `V11` against Supabase.
   - Verify that Hibernate completes schema validation (`ddl-auto: validate`).
   - Confirm Spring Boot starts on `${PORT}`.
7. Copy your assigned Render URL (e.g., `https://timeflow-api.onrender.com`).
8. Test liveness in browser or curl:
   ```bash
   curl https://timeflow-api.onrender.com/api/health
   ```
   *(Expected response: `{"status":"UP"}`)*.

---

## 5. Phase 4 — Vercel Frontend Deployment

1. Log in to [Vercel](https://vercel.com/) and click **Add New...** -> **Project**.
2. Import your GitHub repository (`TimeFlow`).
3. Configure project settings:
   - **Framework Preset**: `Vite`
   - **Root Directory**: Click *Edit* and select `frontend`.
   - **Build Command**: `npm run build`
   - **Output Directory**: `dist`
4. Add **Environment Variables** before deploying:

| Variable | Value | Notes |
|---|---|---|
| `VITE_API_URL` | `https://timeflow-api.onrender.com` | Base URL of deployed Render backend |
| `VITE_ENABLE_DEMO_LOGIN` | `false` | Standard production setting |

5. Click **Deploy**.
6. When deployment finishes, copy the assigned Vercel URL (e.g., `https://timeflow.vercel.app`).

---

## 6. Phase 5 — Synchronize CORS & Verify

1. Return to the **Render Dashboard** -> `timeflow-api` -> **Environment Variables**.
2. Update `CORS_ALLOWED_ORIGINS` with the exact Vercel production URL:
   ```env
   CORS_ALLOWED_ORIGINS=https://timeflow.vercel.app
   ```
   *(If you also use custom domains or preview URLs, provide them as a comma-separated list, e.g.: `https://timeflow.vercel.app,https://yourdomain.com`).*

> [!WARNING]
> Do NOT use wildcard `*` for `CORS_ALLOWED_ORIGINS`. TimeFlow's `SecurityConfig.parseOrigins()` explicitly rejects `*` and will crash the backend on startup.

3. Render will automatically redeploy with the updated CORS configuration.

---

## 7. Post-Deployment Verification Checklist

Perform the following manual smoke tests against the live deployment:

- [ ] **Liveness Probe**: Visit `https://timeflow-api.onrender.com/api/health` -> HTTP 200 `{"status":"UP"}`.
- [ ] **Frontend Load**: Visit `https://timeflow.vercel.app/` -> Auth login view displays cleanly.
- [ ] **User Registration**: Register a new user (`POST /api/auth/signup`) -> Successful redirect to Dashboard.
- [ ] **CORS Verification**: Open Browser DevTools Network tab -> Confirm API requests carry status 200 with header `Access-Control-Allow-Origin: https://timeflow.vercel.app`.
- [ ] **Task CRUD**: Create a task, mark as completed, delete task -> Confirms database read/write.
- [ ] **Timetable**: Add an entry for today -> Confirms scheduling persistence.
- [ ] **Stopwatch**: Start timer, wait 10 seconds, stop timer -> Confirms active timer and time record generation.
- [ ] **Session Expiry / Logout**: Click Logout -> Confirms local token clearance and redirection.

---

## 8. Free-Tier Operational Considerations

Be aware of hosting provider limitations when operating on free tiers:

| Provider | Limitation | Impact & Mitigation |
|---|---|---|
| **Render (Free Web Service)** | Spins down after 15 minutes of inactivity | First request after inactivity will experience a **cold start** delay (approx. 30–50 seconds) while container boots up. The frontend shows standard connection retry messaging. |
| **Supabase (Free Tier)** | Pauses databases after 7 consecutive days of inactivity | A paused project will return connection errors until resumed in Supabase dashboard. |
| **Render Reverse Proxy Hops** | Proxy chain length is not statically contracted | Verify rate limiting using debug logs (`logging.level.com.timeflow.ratelimit=DEBUG`) to confirm distinct IPs generate distinct counter entries. |
