# Job Finder

A Spring Boot REST API for browsing and managing job listings.

## Tech stack

- Java 21
- Spring Boot 3.3.5
- Spring Web, Spring Data JPA, Bean Validation
- PostgreSQL
- Lombok
- Maven

## Getting started

### Prerequisites

- JDK 21+
- Maven 3.9+ (or use the included `mvnw` wrapper, if present)
- A running PostgreSQL instance

### Configuration

The app reads its datasource settings from environment variables (see
`src/main/resources/application.yml`), with local defaults:

| Variable      | Default     |
|---------------|-------------|
| `DB_HOST`     | `localhost` |
| `DB_PORT`     | `5432`      |
| `DB_NAME`     | `jobfinder` |
| `DB_USERNAME` | `postgres`  |
| `DB_PASSWORD` | `postgres`  |
| `PORT`        | `8080`      |

### Run

```bash
mvn spring-boot:run
```

### Test

Tests run against an in-memory H2 database, so no external DB is required:

```bash
mvn test
```

### Build

```bash
mvn clean package
```

## API

| Method | Path            | Description       |
|--------|-----------------|--------------------|
| GET    | `/api/jobs`     | List all jobs      |
| GET    | `/api/jobs/{id}`| Get a job by id    |
| POST   | `/api/jobs`     | Create a job       |
| PUT    | `/api/jobs/{id}`| Update a job       |
| DELETE | `/api/jobs/{id}`| Delete a job       |
