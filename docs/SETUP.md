# TimeFlow Local Setup & Installation Guide

This guide provides step-by-step instructions for configuring and running TimeFlow in a local development environment.

---

## 1. Prerequisites

Ensure the following tools are installed and available on your system `PATH`:

| Requirement | Minimum Version | Verification Command | Purpose |
|---|---|---|---|
| **Node.js** | `18.0.0+` (Recommended `20.x` or `22.x`) | `node -v` | Frontend JavaScript runtime |
| **npm** | `9.0.0+` | `npm -v` | Node package manager |
| **Java Development Kit (JDK)** | `21` (LTS) | `java -version` | Backend Java runtime & compiler |
| **Apache Maven** | `3.9.0+` | `mvn -v` | Backend build tool & dependency resolver |
| **PostgreSQL** | `15.0+` | `psql -V` | Relational database engine |

---

## 2. Local PostgreSQL Setup

TimeFlow requires a PostgreSQL database instance. You can set this up using either a local PostgreSQL installation or Docker.

### Option A: Local PostgreSQL Server
1. Start your local PostgreSQL server service:
   - **Windows**: Start the `postgresql-x64-15` (or higher) service via Services MMC or PowerShell:
     ```powershell
     Start-Service postgresql-x64-15
     ```
   - **macOS (Homebrew)**:
     ```bash
     brew services start postgresql@15
     ```
   - **Linux (Ubuntu/Debian)**:
     ```bash
     sudo systemctl start postgresql
     ```
2. Open the PostgreSQL command-line utility (`psql`) as superuser:
   ```bash
   psql -U postgres
   ```
3. Execute the SQL commands to create a dedicated user and database:
   ```sql
   CREATE USER timeflow WITH PASSWORD 'change-me';
   CREATE DATABASE timeflow OWNER timeflow;
   GRANT ALL PRIVILEGES ON DATABASE timeflow TO timeflow;
   \c timeflow
   GRANT ALL ON SCHEMA public TO timeflow;
   ```
4. Exit `psql`:
   ```sql
   \q
   ```

### Option B: PostgreSQL via Docker
If you prefer running PostgreSQL in a container:
```bash
docker run --name timeflow-postgres \
  -e POSTGRES_USER=timeflow \
  -e POSTGRES_PASSWORD=change-me \
  -e POSTGRES_DB=timeflow \
  -p 5432:5432 \
  -d postgres:16-alpine
```

---

## 3. Backend Setup & Startup

The backend is located in the `backend/` directory.

### 3.1 Configure Environment Variables
1. Navigate to the `backend/` directory:
   ```powershell
   cd backend
   ```
2. Create a local `.env` file by copying the template:
   ```powershell
   cp .env.example .env
   ```
3. Edit `backend/.env` with your local database credentials and a secure random JWT secret:
   ```env
   # Database connection (JDBC URL format is required)
   DATABASE_URL=jdbc:postgresql://localhost:5432/timeflow
   DATABASE_USERNAME=timeflow
   DATABASE_PASSWORD=change-me

   # JWT signing secret (Must be at least 32 characters / 256 bits)
   TIMEFLOW_JWT_SECRET=super-secret-random-development-key-minimum-32-chars

   # Allowed CORS origins for local development
   CORS_ALLOWED_ORIGINS=http://localhost:5173

   # Demo login (leave false for standard authentication)
   ALLOW_DEMO_LOGIN=false

   # Reverse proxy hops (0 for local development)
   TIMEFLOW_TRUSTED_PROXY_HOPS=0
   ```

> [!IMPORTANT]
> The backend automatically loads `backend/.env` into system properties during local execution via `io.github.cdimascio:dotenv-java`. Never commit `backend/.env` to source control.

### 3.2 Optional Administrator Setup
To enable the administrative interface at `/admin/login`, generate a BCrypt hash for an administrator password:
```bash
python3 -c "import bcrypt; print(bcrypt.hashpw(b'your-admin-password', bcrypt.gensalt(rounds=12)).decode())"
```
Then add the following variables to `backend/.env`:
```env
ADMIN_EMAIL=admin@example.com
ADMIN_PASSWORD_HASH=$2a$12$...your.generated.bcrypt.hash...
```
*(If left unset, admin login is cleanly disabled without affecting application startup).*

### 3.3 Compile and Start the Backend
Execute Maven to start the Spring Boot development server:
```powershell
mvn spring-boot:run
```
Upon startup:
1. `backend/.env` is loaded into JVM system properties.
2. Flyway migrations (`V1` through `V11`) execute automatically against your local database.
3. Hibernate validates the schema against JPA entities (`ddl-auto: validate`).
4. The API server starts listening on `http://localhost:8080/api`.

---

## 4. Frontend Setup & Startup

The frontend is located in the `frontend/` directory.

### 4.1 Install Node Dependencies
Open a separate terminal window and navigate to `frontend/`:
```powershell
cd frontend
npm install
```

### 4.2 Configure Frontend Environment (Optional)
By default, the Vite dev server proxies requests from `/api` directly to `http://localhost:8080`.
If you wish to customize frontend settings, create `frontend/.env.local`:
```env
# Leave unset or empty for Vite dev proxy to localhost:8080
# VITE_API_URL=http://localhost:8080

# Enable public demo button in authentication view
VITE_ENABLE_DEMO_LOGIN=false
```

### 4.3 Start the Vite Development Server
```powershell
npm run dev
```
The application will start and output the local development URL:
```text
  VITE v6.2.3  ready in 240 ms

  ➜  Local:   http://localhost:5173/
  ➜  Network: use --host to expose
```
Open `http://localhost:5173/` in your web browser.

---

## 5. Verifying the Setup

1. Open `http://localhost:5173/` in your browser.
2. Click **Create an account** on the login screen.
3. Register a test user (e.g., `alice@example.com`, username `alice`, password `Password123!`).
4. You should be directed to the TimeFlow Dashboard.
5. Create a Task and a Timetable Entry to verify end-to-end database persistence.

---

## 6. Common Startup Problems & Troubleshooting

### Issue 1: `java.lang.IllegalArgumentException: TIMEFLOW_JWT_SECRET is not set (or is too short)`
- **Cause**: The `TIMEFLOW_JWT_SECRET` environment variable is either missing from `backend/.env` or contains fewer than 32 characters.
- **Resolution**: Provide a random secret string of at least 32 characters in `backend/.env`:
  ```env
  TIMEFLOW_JWT_SECRET=super-secret-development-key-that-exceeds-32-bytes
  ```

### Issue 2: `Connection refused` / Database Connection Error
- **Cause**: PostgreSQL is not running or is not listening on port 5432.
- **Resolution**:
  - Check whether PostgreSQL service is running (`Get-Service postgresql*` or `sudo systemctl status postgresql`).
  - Verify port 5432 availability with `netstat -ano | findstr 5432` or `nc -zv localhost 5432`.
  - Check that the user `timeflow` exists and password matches `backend/.env`.

### Issue 3: `Cannot load driver class: org.postgresql.Driver` or Invalid JDBC URL
- **Cause**: The `DATABASE_URL` format is missing the `jdbc:` protocol prefix (e.g., using `postgresql://localhost:5432/timeflow` instead of `jdbc:postgresql://localhost:5432/timeflow`).
- **Resolution**: Ensure the URL begins with `jdbc:postgresql://`.

### Issue 4: Port Conflicts (`Port 8080 or 5173 is already in use`)
- **Backend (Port 8080)**: Another process is using port 8080. You can change the port in `backend/.env`:
  ```env
  PORT=8081
  ```
  *(Remember to update the proxy target in `frontend/vite.config.ts` or set `VITE_API_URL=http://localhost:8081` in `frontend/.env.local`).*
- **Frontend (Port 5173)**: Vite will automatically offer the next port (e.g. 5174). If you change frontend port, update `CORS_ALLOWED_ORIGINS` in `backend/.env`.

### Issue 5: `Java version mismatch: class file has wrong version 65.0, should be 61.0`
- **Cause**: TimeFlow requires JDK 21. Your terminal is using JDK 17 or older.
- **Resolution**: Set `JAVA_HOME` to JDK 21:
  - Windows PowerShell:
    ```powershell
    $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
    ```
  - Linux / macOS:
    ```bash
    export JAVA_HOME=/usr/lib/jvm/java-21-openjdk
    export PATH=$JAVA_HOME/bin:$PATH
    ```
