# TimeFlow

TimeFlow is an enterprise-grade personal productivity and time-management system. It brings together structured daily planning, calendar timetable patterns, learning roadmaps, task prioritization, and stopwatch time tracking with an administrative portal and sandboxed demo mode.

---

## Key Features

- **Dynamic Dashboard & Insights**: Live overview of today's schedule, prioritized tasks, active timers, and productivity scores.
- **Visual Timetable & Scheduling**: Reusable weekly timetable patterns, per-date overrides, and designated holiday schedules.
- **Prioritized Task Management**: Organized tasks with categories, color chips, deadlines, and direct associations with learning goals.
- **Skill Roadmaps & Learning Areas**: Structured monthly roadmaps, topic carry-forward rollover, and skill progress tracking.
- **Real-Time Stopwatch & Time Records**: Persisted active timer and historical time tracking with planned vs. actual comparison.
- **Productivity Analytics**: Daily, weekly, and monthly trend reporting with interactive charts.
- **Administrator Management Portal**: Dedicated administrative portal with system health monitoring, user management, temporary bans, demo session management, settings governance, and immutable audit logs.
- **Public Demo Mode**: One-click sandboxed demo session with sample data and automated lifecycle expiration.
- **Accessible & Responsive Design System**: Built with Tailwind CSS v4 and Plus Jakarta Sans typography, meeting WCAG 2.1 AA accessibility standards across mobile and desktop breakpoints.

---

## Technology Stack

### Frontend
- **Framework**: [React 19](https://react.dev/) + [TypeScript 5.8](https://www.typescriptlang.org/)
- **Build Tool**: [Vite 6](https://vitejs.dev/)
- **Styling**: [Tailwind CSS v4](https://tailwindcss.com/)
- **Animation**: [Motion 12](https://motion.dev/)
- **Data Visualization**: [Recharts 3.10](https://recharts.org/)
- **Icons**: [Lucide React](https://lucide.dev/)

### Backend
- **Framework**: [Spring Boot 3.4.5](https://spring.io/projects/spring-boot)
- **Language**: [Java 21 LTS](https://adoptium.net/)
- **Security**: Spring Security 6 (Stateless JWT, Dual Filter Chains)
- **Data Access**: Spring Data JPA + Hibernate
- **Connection Pool**: HikariCP
- **Migrations**: [Flyway](https://flywaydb.org/) (PostgreSQL 15+)
- **JSON / JWT**: Jackson + JJWT 0.12.6

---

## Project Structure

```text
TimeFlow/
├── docs/                      # Core project documentation
│   ├── ARCHITECTURE.md        # System architecture and design patterns
│   ├── SETUP.md               # Local installation and development setup
│   ├── DATABASE.md            # PostgreSQL schemas and Flyway migrations
│   ├── API.md                 # REST API endpoint reference and error formats
│   ├── TESTING.md             # Testing guide, linting, and quality status
│   ├── DEPLOYMENT.md          # Cloud deployment guide (Vercel, Render, Supabase)
│   └── SECURITY.md            # Security policy, credential management, and rate limiting
├── backend/                   # Spring Boot application
│   ├── src/main/java/         # Java 21 controllers, services, repositories, entities
│   ├── src/main/resources/    # application.yml and Flyway migrations (V1..V11)
│   ├── src/test/              # JUnit 5 unit and PostgreSQL integration tests
│   ├── pom.xml                # Maven build configuration
│   └── .env.example           # Backend environment template
├── frontend/                  # React + Vite application
│   ├── src/                   # React components, UI kit, contexts, and API clients
│   ├── index.html             # HTML entry point with font loading
│   ├── package.json           # Node dependencies and scripts
│   ├── vite.config.ts         # Vite build configuration
│   ├── vercel.json            # Vercel SPA rewrite rules
│   └── .env.example           # Frontend environment template
└── README.md                  # Project overview and index
```

---

## Documentation Index

Explore the comprehensive documentation in the `docs/` folder:

1. [**Architecture Guide**](docs/ARCHITECTURE.md): Frontend/backend architecture, state management, and design patterns.
2. [**Local Setup Guide**](docs/SETUP.md): Step-by-step local development setup for frontend, backend, and PostgreSQL.
3. [**Database & Migrations**](docs/DATABASE.md): PostgreSQL schema definitions, table relationships, and Flyway migration execution.
4. [**REST API Reference**](docs/API.md): Complete catalog of user and admin endpoints, request/response models, and status codes.
5. [**Testing & Quality Assurance**](docs/TESTING.md): Running frontend and backend test suites, type checking, and integration tests.
6. [**Deployment Guide**](docs/DEPLOYMENT.md): Production deployment to GitHub, Supabase, Render, and Vercel.
7. [**Security Policy & Hardening**](docs/SECURITY.md): Credential protection, JWT lifecycles, admin authentication, rate limiting, and CORS.

---

## Quick Start (Local Development)

### 1. Start Backend
```powershell
cd backend
cp .env.example .env
# Edit .env with your PostgreSQL credentials & JWT secret
mvn spring-boot:run
```

### 2. Start Frontend
```powershell
cd frontend
npm install
npm run dev
```
Open [http://localhost:5173](http://localhost:5173) in your browser.
