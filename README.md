# EEI6369 Lab Assessment: Cloud Architecture and DevSecOps on AWS

| | |
|---|---|
| **Module** | EEI6369 – Cloud Computing, The Open University of Sri Lanka |
| **Student** | K D C Senevirathna |
| **Registration no.** | 421642801 |
| **S number** | S92082801 |
| **Region** | Asia Pacific (Sydney) – `ap-southeast-2` |

A containerised Java Spring Boot REST API running on Amazon EC2, storing data in a private Amazon RDS PostgreSQL database inside a custom VPC. A GitHub Actions pipeline builds the code, runs SonarCloud static analysis, scans the container image with Trivy, and publishes it to Amazon ECR.

---

## 1. Architecture

![Architecture diagram](docs/architecture.png)

```mermaid
flowchart LR
    U[User / curl / browser] -->|HTTP 80 -> 8080| IGW[Internet Gateway]
    subgraph VPC["StudentLab-VPC 10.0.0.0/16 (ap-southeast-2)"]
        subgraph PUB["Public Subnet 10.0.1.0/24"]
            EC2["EC2 + Docker<br/>student-api (non-root)<br/>App-SG"]
        end
        subgraph PRIV["Private Subnets 10.0.2.0/24 and 10.0.3.0/24"]
            RDS[("RDS PostgreSQL<br/>database-1<br/>DB-SG")]
        end
    end
    IGW --> EC2
    EC2 -->|TCP 5432, TLS| RDS
    GH[GitHub Actions] --> SQ[SonarCloud]
    GH --> TR[Trivy scan]
    TR --> ECR[Amazon ECR student-api:SHA]
```

### Network plan

| Resource | Value |
|---|---|
| VPC | `StudentLab-VPC` – `10.0.0.0/16`, Internet Gateway attached |
| Public-Subnet-1 | `10.0.1.0/24` – ap-southeast-2b (hosts EC2) |
| Private-Subnet-1 | `10.0.2.0/24` – ap-southeast-2c (hosts RDS) |
| Private-Subnet-2 | `10.0.3.0/24` – ap-southeast-2b (second private subnet) |
| Public route table | `10.0.0.0/16 -> local`, `0.0.0.0/0 -> IGW` |
| Private route table | `10.0.0.0/16 -> local` only (no IGW, no NAT) |

### Security groups (least privilege)

| Group | Direction | Port | Source |
|---|---|---|---|
| **App-SG** (EC2) | Inbound | 22 (SSH) | Administrator IP |
| | Inbound | 8080 / 80 (HTTP) | `0.0.0.0/0` |
| | Outbound | All | `0.0.0.0/0` |
| **DB-SG** (RDS) | Inbound | 5432 (PostgreSQL) | **App-SG** (security-group reference, not an IP) |

The database has **Public access = No**, and the application connects with `sslmode=require`.

---

## 2. Technology stack

- Java 17, Spring Boot (Web MVC, Data JPA, Actuator), Maven
- PostgreSQL on Amazon RDS (JDBC driver `org.postgresql`)
- Docker multi-stage build (`maven:3.9-eclipse-temurin-17` then `eclipse-temurin:17-jre-alpine`), non-root runtime user
- GitHub Actions, SonarCloud (SAST), Trivy (image scan), Amazon ECR

## 3. Repository structure

```
.
├── .github/workflows/devsecops.yml   # CI/CD pipeline
├── src/main/java/lk/ac/ousl/student_api/
│   ├── StudentApiApplication.java
│   ├── Student.java                  # JPA entity (id, name, course)
│   ├── StudentRepository.java        # Spring Data JPA repository
│   └── StudentController.java        # REST endpoints
├── src/main/resources/application.properties
├── Dockerfile                        # multi-stage, non-root
├── pom.xml
├── docs/architecture.png
├── scripts/demo.sh                   # live-demo helper for the EC2 host
└── README.md
```

## 4. REST API

Base path: `/api/students`

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/students` | Create a student record |
| `GET` | `/api/students` | List all student records |
| `GET` | `/actuator/health` | Health probe including database status |

Example:

```bash
curl -X POST http://<HOST>/api/students \
  -H "Content-Type: application/json" \
  -d '{"name":"Dilshan","course":"Software Engineering"}'

curl http://<HOST>/api/students
curl http://<HOST>/actuator/health
```

## 5. Configuration

No secrets are stored in the repository. `application.properties` reads the database settings from environment variables:

| Variable | Meaning |
|---|---|
| `DB_HOST` | RDS endpoint hostname |
| `DB_USER` | Database user (`postgres`) |
| `DB_PASS` | Database password |

```properties
spring.datasource.url=jdbc:postgresql://${DB_HOST}:5432/postgres?sslmode=require
spring.datasource.username=${DB_USER}
spring.datasource.password=${DB_PASS}
spring.jpa.hibernate.ddl-auto=update
management.endpoints.web.exposure.include=health,info
management.endpoint.health.show-details=always
```

## 6. Run locally

Requires JDK 17 and a reachable PostgreSQL instance.

```bash
export DB_HOST=localhost DB_USER=postgres DB_PASS=<password>
./mvnw spring-boot:run
```

Or with Docker:

```bash
docker build -t student-api:latest .
docker run -d -p 8080:8080 \
  -e DB_HOST=<host> -e DB_USER=postgres -e DB_PASS=<password> \
  --name student-app student-api:latest
```

## 7. Deploy on AWS (summary)

1. **VPC** – create `StudentLab-VPC` (`10.0.0.0/16`) with an Internet Gateway; create the three subnets above; add a public route table (`0.0.0.0/0 -> IGW`) associated with Public-Subnet-1 and a private route table (local only) associated with both private subnets. No NAT Gateway.
2. **Security groups** – create `App-SG` and `DB-SG` (DB-SG allows 5432 from App-SG only).
3. **RDS** – create a PostgreSQL instance (Free Tier template), private, attached to `DB-SG`, then note the endpoint.
4. **EC2** – launch Amazon Linux 2023 in Public-Subnet-1 with `App-SG`, then install Docker:
   ```bash
   sudo dnf install -y docker git
   sudo systemctl enable --now docker
   sudo usermod -aG docker ec2-user      # log out and back in
   ```
5. **Build and run** on the instance:
   ```bash
   git clone https://github.com/DilSenevirathna/EEI6369_LAB_TEST_421642801.git
   cd EEI6369_LAB_TEST_421642801
   docker build -t student-api:latest .
   docker run -d --restart unless-stopped -p 80:8080 \
     -e DB_HOST=<rds-endpoint> -e DB_USER=postgres -e DB_PASS=<rds-password> \
     --name student-app student-api:latest
   ```
6. **Verify** – `curl http://localhost/actuator/health` returns `"status":"UP"` with the `db` component `UP`.

## 8. CI/CD pipeline (`.github/workflows/devsecops.yml`)

Triggered on every push to `main`.

| # | Stage | Tooling | Gate |
|---|---|---|---|
| 1 | Build | Maven `verify`, JDK 17 (Temurin) | Compile failure stops the run |
| 2 | SAST | SonarCloud (`sonar-maven-plugin`) | Quality Gate reported on SonarCloud |
| 3 | Package | `docker build -t student-api:${{ github.sha }}` | Image tagged with commit SHA |
| 4 | Scan | Trivy, severity `CRITICAL`, `exit-code: 1`, `ignore-unfixed` | Pipeline fails on a fixable critical CVE |
| 5 | Publish | `configure-aws-credentials`, `amazon-ecr-login`, `docker push` | Runs only if the scan passed |

**Required GitHub secrets** (Settings -> Secrets and variables -> Actions):

| Secret | Purpose |
|---|---|
| `SONAR_TOKEN` | SonarCloud analysis token |
| `AWS_ACCESS_KEY_ID` | IAM user with ECR push permission |
| `AWS_SECRET_ACCESS_KEY` | IAM user secret |

SonarCloud organisation and project key are defined as properties in `pom.xml`. *Automatic Analysis* must be disabled in the SonarCloud project so CI analysis can run.

## 9. Security measures

- RDS in private subnets, **Public access = No**, no route to the internet
- DB-SG accepts 5432 **only from App-SG**
- TLS to the database (`sslmode=require`, TLS 1.3 verified with `psql`)
- Container runs as non-root user `appuser`; minimal JRE Alpine runtime image
- Secrets supplied as environment variables and GitHub secrets, never committed
- Trivy gate prevents publishing images with fixable critical vulnerabilities

## 10. FinOps

All resources fit the AWS Free Tier / free-plan credits: one micro EC2 instance, one micro RDS instance, one small ECR repository, standard VPC networking. A **NAT Gateway was deliberately not deployed** (about USD 32+/month). See the report for the cost table.

## 11. Teardown

Delete resources immediately after the viva:

```bash
aws ec2 terminate-instances --instance-ids <instance-id> --region ap-southeast-2
aws rds delete-db-instance --db-instance-identifier database-1 \
  --skip-final-snapshot --delete-automated-backups --region ap-southeast-2
aws ecr delete-repository --repository-name student-api --force --region ap-southeast-2
```

Then delete the subnets, custom route tables, security groups, Internet Gateway and VPC (console: VPC -> Delete VPC), remove the pipeline IAM access keys, and delete the GitHub secrets.

## 12. Live demonstration commands

Run on the EC2 host (EC2 Instance Connect). `scripts/demo.sh` runs the same steps with pauses for narration.

```bash
# set once
export DB_HOST=<rds-endpoint>
export BASE=http://localhost          # container published on host port 80

# 1. App is running, from a non-root user, with its port mapping
docker ps
docker exec student-app whoami

# 2. Health: overall UP and database UP
curl -s $BASE/actuator/health | python3 -m json.tool

# 3. Create and read a record through the API
curl -s -X POST $BASE/api/students -H "Content-Type: application/json" \
  -d '{"name":"Demo Student","course":"Cloud Computing"}'; echo
curl -s $BASE/api/students | python3 -m json.tool

# 4. Prove the data is in RDS, over TLS
read -s -p "DB password: " PGPASSWORD; export PGPASSWORD; echo
psql "host=$DB_HOST user=postgres dbname=postgres sslmode=require" \
  -c "SELECT * FROM student;" \
  -c "SELECT ssl, version, cipher FROM pg_stat_ssl WHERE pid = pg_backend_pid();"

# 5. RDS resolves to a private address
getent hosts $DB_HOST
```

From **AWS CloudShell** (region `ap-southeast-2`): console evidence of the network and security design.

```bash
R=ap-southeast-2
VPC=$(aws ec2 describe-vpcs --region $R --filters Name=cidr,Values=10.0.0.0/16 \
      --query 'Vpcs[0].VpcId' --output text)

# Subnets, CIDRs and AZs
aws ec2 describe-subnets --region $R --filters Name=vpc-id,Values=$VPC \
  --query 'Subnets[].[Tags[?Key==`Name`]|[0].Value,CidrBlock,AvailabilityZone]' --output table

# Route tables: public has an IGW route, private does not
aws ec2 describe-route-tables --region $R --filters Name=vpc-id,Values=$VPC \
  --query 'RouteTables[].{Id:RouteTableId,Routes:Routes[].[DestinationCidrBlock,GatewayId],Subnets:Associations[].SubnetId}' --output json

# DB-SG: 5432 allowed only from App-SG (source is a security-group ID)
aws ec2 describe-security-groups --region $R --filters Name=group-name,Values=DB-SG \
  --query 'SecurityGroups[0].IpPermissions' --output json

# RDS is private
aws rds describe-db-instances --region $R --db-instance-identifier database-1 \
  --query 'DBInstances[0].[DBInstanceIdentifier,DBInstanceClass,PubliclyAccessible,Endpoint.Address]' --output table

# Image published by the pipeline, tagged with the commit SHA
aws ecr describe-images --region $R --repository-name student-api \
  --query 'sort_by(imageDetails,&imagePushedAt)[-1].[imageTags,imagePushedAt]' --output json
```

From your **own laptop**: the database must not be reachable from the internet.

```powershell
Test-NetConnection <rds-endpoint> -Port 5432     # TcpTestSucceeded : False
```

Trigger the pipeline live:

```bash
git commit --allow-empty -m "Demo: trigger pipeline" && git push origin main
# then open GitHub -> Actions and show Build/Sonar, Trivy and ECR push turning green
```

## 13. Known limitations and future work

- Only create and list endpoints are implemented (no update/delete).
- Unit tests are skipped in CI (`-DskipTests`) because the context test needs a database; add a test profile or Testcontainers.
- Single EC2 host and single-AZ database; enable RDS Multi-AZ and place the app behind an ALB with Auto Scaling for resilience.
- Use `sslmode=verify-full` with the RDS CA bundle, AWS Secrets Manager for credentials, and GitHub OIDC instead of long-lived IAM keys.
- Restrict SSH to a single administrator IP.
