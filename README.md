<div align="center">

# 🛡️ SentinelAI

**Enterprise AI Governance, Cost Control & PII Masking Gateway**  
*Gobernanza de IA empresarial, control de presupuestos y enmascaramiento de datos sensibles*

[![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Angular](https://img.shields.io/badge/Angular-Modern-DD0031?style=for-the-badge&logo=angular&logoColor=white)](https://angular.dev/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-316192?style=for-the-badge&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Flyway](https://img.shields.io/badge/Flyway-Migrations-CC0200?style=for-the-badge&logo=flyway&logoColor=white)](https://flywaydb.org/)
[![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)](https://www.docker.com/)

[🇬🇧 English](#-english) • [🇪🇸 Español](#-español)

</div>

---

## 🇬🇧 English

### 📋 Overview

**SentinelAI** is an enterprise AI proxy and governance platform designed to give organizations full visibility and control over their generative AI usage. It ensures every department stays aware of its monthly AI budget while preventing sensitive corporate or personal data (PII) from leaking to external LLM providers.

#### Key Features
* **API Key Authentication & Rate Limiting:** Departmental access secured via `SHA-256` hashed API keys with per-minute request throttling.
* **Zero-Leak PII Masking:** Automatically detects and redacts sensitive data (emails, IDs, IBANs, phone numbers) *before* prompts leave the corporate network. Original unmasked prompts are **never** persisted in plain text.
* **Model Pricing Catalog & Cost Tracking:** Calculates exact request costs based on input/output token usage and per-model pricing tiers.
* **Proactive Budget Alerts & Hard Limits:** Triggers visual warnings in the dashboard when a department reaches **80%** of its monthly allowance and blocks requests once **100%** is reached.
* **Role-Based Dashboards:**
  * **IT Governance View:** Organization-wide spending charts, department comparisons, and threshold alerts.
  * **Department View:** Granular consumption breakdown by AI model and masked audit receipts.
* **Interactive Live Playground:** Test prompts across departments in real time—observe PII redaction, AI responses, live chart updates, and automatic budget enforcement.

---

### 🏗️ Architecture & Request Pipeline

SentinelAI follows a **Monorepo + Layered Architecture** (`controller` → `service` → `client` / `repository`) designed for strict separation of concerns and agent-assisted development.

```text
┌────────────┐    1. Prompt + API Key    ┌───────────────────────────────────────────────────────┐
│ Department │ ────────────────────────► │                  SentinelAI Backend                   │
│ / App / UI │                           │                                                       │
└────────────┘                           │  [Security Filter]                                    │
                                         │   ├─ Validate SHA-256 API Key                         │
                                         │   └─ Enforce Rate Limit (req/min)                     │
                                         │           │                                           │
                                         │           ▼                                           │
                                         │  [BudgetService]                                      │
                                         │   └─ Check monthly quota (Pessimistic DB Lock)        │
                                         │           │                                           │
                                         │           ▼                                           │
                                         │  [PiiMaskingService]                                  │
                                         │   └─ Redact PII -> Immutable SanitizedPrompt          │
                                         │           │                                           │
                                         │           ├────────────────────────┐                  │
                                         │           ▼                        ▼                  │
                                         │  [AiClient (Real / Mock)]   [PostgreSQL + Flyway]     │
                                         │   └─ Send clean prompt      └─ Save masked prompt,    │
                                         │      & count tokens            tokens & receipt cost  │
                                         └───────────────────────────────────────────────────────┘
```

#### Repository Structure

```text
sentinel-ai/
├── AGENTS.md                        # Architectural rules & privacy constraints for AI agents
├── docker-compose.yml               # PostgreSQL, Backend, and Frontend orchestration
├── backend/
│   └── src/main/java/com/sentinelai/
│       ├── config/                  # HTTP clients, Jackson & AI provider beans (Real vs Mock)
│       ├── security/                # SHA-256 API Key filter & per-minute rate limiter
│       ├── controller/              # REST endpoints (Gateway, Analytics, Admin)
│       ├── service/                 # PiiMaskingService, BudgetService, CostService, GatewayService
│       ├── client/                  # AiClient interface + HttpAiClient & LocalMockAiClient
│       ├── repository/              # Spring Data JPA repositories
│       ├── entity/                  # JPA entities (Department, ApiKey, AiModel, UsageReceipt)
│       └── dto/                     # Immutable Java 21 records (SanitizedPrompt, etc.)
│   └── src/main/resources/db/migration/  # Versioned Flyway SQL scripts (V1__..., V2__...)
└── frontend/                        # Modern Angular (Standalone Components + Signals)
    └── src/app/
        ├── core/                    # Typed HTTP services, models, role context
        └── features/
            ├── playground/          # Interactive Live Playground
            ├── it-dashboard/        # Global IT cost analytics & 80% threshold alerts
            └── dept-dashboard/      # Department-level usage & model breakdown
```

---

### 🛠️ Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Frontend** | Angular (Standalone Components, Signals, TypeScript) |
| **Backend** | Java 21, Spring Boot, Spring Security, Spring Data JPA |
| **Database** | PostgreSQL, Flyway (Schema Migrations) |
| **Security** | SHA-256 API Key Hashing, Pessimistic Locking (`FOR UPDATE`), PII Regex Engine |
| **Testing** | JUnit 5, Testcontainers (PostgreSQL), WireMock (External AI Simulation) |
| **Infrastructure** | Docker, Docker Compose |

---

### 🚀 Getting Started

#### Prerequisites
* [Docker](https://docs.docker.com/get-docker/) & Docker Compose
* [Java 21](https://adoptium.net/) & Maven/Gradle (for local backend development)
* [Node.js 20+](https://nodejs.org/) & Angular CLI (for local frontend development)

#### Quick Start (Docker)
```bash
# 1. Clone the repository
git clone https://github.com/your-org/sentinel-ai.git
cd sentinel-ai

# 2. Configure environment variables
cp .env.example .env

# 3. Start PostgreSQL, Backend, and Frontend
docker-compose up --build
```
* **Frontend / Live Playground:** `http://localhost:4200`
* **Backend API:** `http://localhost:8080`

#### Running Tests
```bash
cd backend
./mvnw test
```
*Unit tests run via **JUnit 5**, external AI responses/failures are mocked with **WireMock**, and database persistence/migrations are verified against a real PostgreSQL instance using **Testcontainers**.*

---

### 🗺️ 4-Week Development Roadmap

* **Week 1 — Foundation, Database Schema & Security:** Set up monorepo structure, Docker Compose, Flyway initial migrations (`V1`), SHA-256 API key validation filter, per-minute rate limiting, and initial Testcontainers suite.
* **Week 2 — PII Engine, AI Pipeline & Budget Enforcement:** Implement `PiiMaskingService`, dual `AiClient` (Local Mock + HTTP), token-based `CostService`, concurrent quota checks (`SELECT ... FOR UPDATE`), and WireMock/JUnit test suites.
* **Week 3 — Analytics API & Angular Dashboards:** Build aggregation queries for IT and department views, implement Angular dashboards with Signals, and configure visual alerts at the **80%** budget threshold.
* **Week 4 — Live Playground, Seed Data & Final Packaging:** Build the interactive Live Playground, add realistic demo scenarios via Flyway (`V2`), perform a full PII leak audit, and finalize multi-stage Docker builds.

---
---

## 🇪🇸 Español

### 📋 Descripción General

**SentinelAI** es una plataforma empresarial de gobernanza y proxy de IA diseñada para que las organizaciones mantengan visibilidad y control total sobre el consumo de inteligencia artificial generativa. Permite que cada departamento sea consciente de su tarifa mensual mientras evita la filtración de información sensible (PII) hacia proveedores externos.

#### Características Principales
* **Autenticación mediante API Keys y Rate Limiting:** Acceso departamental protegido con claves hasheadas en `SHA-256` y control de peticiones por minuto.
* **Enmascaramiento PII sin fugas:** Detecta y sustituye datos sensibles (correos, DNI/NIF, IBAN, teléfonos) *antes* de enviar el prompt a la IA. El prompt original sin enmascarar **nunca** se guarda en claro en la base de datos.
* **Catálogo de precios por modelo y cálculo de costes:** Calcula el gasto exacto de cada petición según los tokens consumidos y la tarifa del modelo seleccionado.
* **Alertas preventivas (80%) y bloqueo automático (100%):** Muestra avisos visuales en el dashboard cuando un departamento alcanza el **80%** de su presupuesto mensual y bloquea nuevas peticiones al llegar al **100%**.
* **Dashboards diferenciados por rol:**
  * **Vista Equipo IT:** Gráficas globales de gasto por departamento, comparativas y alertas de umbral.
  * **Vista Departamento:** Consumo detallado por modelo de IA e historial de recibos con los prompts ya enmascarados.
* **Live Playground Interactivo:** Permite seleccionar cualquier departamento, probar el enmascaramiento de datos sensibles en tiempo real, ver la respuesta de la IA, comprobar cómo sube el gasto en las gráficas y verificar el bloqueo al agotar el saldo.

---

### 🏗️ Arquitectura y Flujo de Peticiones

SentinelAI sigue una arquitectura de **Monorepo + Capas Técnicas** (`controller` → `service` → `client` / `repository`) pensada para mantener fronteras claras entre responsabilidades y facilitar el desarrollo asistido por agentes.

```text
┌──────────────┐   1. Prompt + API Key   ┌───────────────────────────────────────────────────────┐
│ Departamento │ ──────────────────────► │                  Backend SentinelAI                   │
│ / App / UI   │                         │                                                       │
└──────────────┘                         │  [Filtro de Seguridad]                                │
                                         │   ├─ Validar API Key (SHA-256)                        │
                                         │   └─ Controlar límite de peticiones (req/min)         │
                                         │           │                                           │
                                         │           ▼                                           │
                                         │  [BudgetService]                                      │
                                         │   └─ Comprobar saldo mensual (Bloqueo pesimista BD)   │
                                         │           │                                           │
                                         │           ▼                                           │
                                         │  [PiiMaskingService]                                  │
                                         │   └─ Enmascarar PII -> SanitizedPrompt inmutable      │
                                         │           │                                           │
                                         │           ├────────────────────────┐                  │
                                         │           ▼                        ▼                  │
                                         │  [AiClient (Real / Mock)]   [PostgreSQL + Flyway]     │
                                         │   └─ Enviar prompt limpio   └─ Guardar prompt limpio, │
                                         │      y contar tokens           tokens y recibo        │
                                         └───────────────────────────────────────────────────────┘
```

#### Estructura del Repositorio

```text
sentinel-ai/
├── AGENTS.md                        # Reglas de arquitectura y privacidad para los agentes de código
├── docker-compose.yml               # Orquestación de PostgreSQL, Backend y Frontend
├── backend/
│   └── src/main/java/com/sentinelai/
│       ├── config/                  # Configuración HTTP, Jackson y beans de IA (Real vs Mock)
│       ├── security/                # Filtro API Key (SHA-256) y Rate Limiter por minuto
│       ├── controller/              # Endpoints REST (Gateway, Analytics, Admin)
│       ├── service/                 # PiiMaskingService, BudgetService, CostService, GatewayService
│       ├── client/                  # Interfaz AiClient + HttpAiClient y LocalMockAiClient
│       ├── repository/              # Repositorios Spring Data JPA
│       ├── entity/                  # Entidades JPA (Department, ApiKey, AiModel, UsageReceipt)
│       └── dto/                     # Records inmutables de Java 21 (SanitizedPrompt, etc.)
│   └── src/main/resources/db/migration/  # Migraciones SQL versionadas con Flyway (V1__..., V2__...)
└── frontend/                        # Angular moderno (Standalone Components + Signals)
    └── src/app/
        ├── core/                    # Servicios HTTP tipados, modelos TS y contexto de rol
        └── features/
            ├── playground/          # Live Playground interactivo
            ├── it-dashboard/        # Analítica global para IT y alertas del 80%
            └── dept-dashboard/      # Consumo por departamento y desglose por modelo
```

---

### 🛠️ Stack Tecnológico

| Capa | Tecnologías |
| :--- | :--- |
| **Frontend** | Angular (Standalone Components, Signals, TypeScript) |
| **Backend** | Java 21, Spring Boot, Spring Security, Spring Data JPA |
| **Base de Datos** | PostgreSQL, Flyway (Migraciones versionadas) |
| **Seguridad** | Hashing SHA-256 para API Keys, bloqueo transaccional (`FOR UPDATE`), motor Regex PII |
| **Testing** | JUnit 5, Testcontainers (PostgreSQL), WireMock (Simulación de IA externa) |
| **Infraestructura** | Docker, Docker Compose |

---

### 🚀 Puesta en Marcha

#### Prerrequisitos
* [Docker](https://docs.docker.com/get-docker/) y Docker Compose
* [Java 21](https://adoptium.net/) y Maven/Gradle (para desarrollo local del backend)
* [Node.js 20+](https://nodejs.org/) y Angular CLI (para desarrollo local del frontend)

#### Arranque Rápido con Docker
```bash
# 1. Clonar el repositorio
git clone https://github.com/tu-org/sentinel-ai.git
cd sentinel-ai

# 2. Configurar variables de entorno
cp .env.example .env

# 3. Levantar PostgreSQL, Backend y Frontend
docker-compose up --build
```
* **Frontend / Live Playground:** `http://localhost:4200`
* **API Backend:** `http://localhost:8080`

#### Ejecución de Tests
```bash
cd backend
./mvnw test
```
*Los tests unitarios se ejecutan con **JUnit 5**, las respuestas y fallos de proveedores IA externos se simulan con **WireMock**, y la persistencia junto con las migraciones Flyway se validan contra un contenedor real de PostgreSQL mediante **Testcontainers**.*

---

### 🗺️ Planificación a 4 Semanas

* **Semana 1 — Cimientos, Esquema de Datos y Seguridad:** Estructura del monorepo, Docker Compose, migración inicial Flyway (`V1`), filtro de validación SHA-256, rate limiter por minuto y primeros tests con Testcontainers.
* **Semana 2 — Motor PII, Pipeline de IA y Control de Presupuesto:** Implementación de `PiiMaskingService`, cliente dual `AiClient` (Mock local + HTTP), `CostService` por tokens, control de concurrencia en cuotas (`SELECT ... FOR UPDATE`) y batería de tests JUnit + WireMock.
* **Semana 3 — API de Analítica y Dashboards en Angular:** Consultas agregadas para IT y departamentos, construcción de vistas en Angular con Signals y alertas visuales al alcanzar el **80%** de consumo.
* **Semana 4 — Live Playground, Datos Semilla y Empaquetado:** Desarrollo del Live Playground interactivo, migración Flyway de datos demo (`V2`), auditoría final anti-fugas de PII y empaquetado Docker multi-stage.
