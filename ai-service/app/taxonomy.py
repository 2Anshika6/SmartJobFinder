"""Deterministic skill taxonomy for Phase 6's zero-cost pass.

Each canonical skill maps to the surface forms a JD might actually use ("k8s" -> Kubernetes). Matching is
word-boundary, case-insensitive, and reports the exact substring that matched so the caller can quote it back
as evidence — the taxonomy pass never has to guess at a quote the way free text generation would.

This is a starter set (~100 entries) covering the skill families that show up across the tracker's tiers
(§6, Phase 4a), not the full ~400-entry set the plan sizes for at scale. Extending it is additive: add an
entry, nothing else changes.
"""

from __future__ import annotations

CATEGORY_LANGUAGE = "LANGUAGE"
CATEGORY_FRAMEWORK = "FRAMEWORK"
CATEGORY_DATABASE = "DATABASE"
CATEGORY_CLOUD = "CLOUD"
CATEGORY_TOOL = "TOOL"
CATEGORY_PRACTICE = "PRACTICE"
# Spoken/written languages (German, French, ...) — a distinct category from CATEGORY_LANGUAGE (programming
# languages) so "German" and "Go" never collide in the domain-coverage grouping. A JD that states one as
# required (common for on-site EU/APAC roles) now actually counts against requiredSkillCoverage when the
# candidate doesn't have it, instead of being silently invisible to the scorer.
CATEGORY_SPOKEN_LANGUAGE = "SPOKEN_LANGUAGE"

# canonical skill -> (category, [aliases...]). The canonical name itself is always an implicit alias.
TAXONOMY: dict[str, tuple[str, list[str]]] = {
    "Java": (CATEGORY_LANGUAGE, []),
    "Python": (CATEGORY_LANGUAGE, []),
    "JavaScript": (CATEGORY_LANGUAGE, ["JS"]),
    "TypeScript": (CATEGORY_LANGUAGE, ["TS"]),
    "Go": (CATEGORY_LANGUAGE, ["Golang"]),
    "C++": (CATEGORY_LANGUAGE, ["CPP"]),
    "C#": (CATEGORY_LANGUAGE, ["C Sharp", "CSharp"]),
    "Rust": (CATEGORY_LANGUAGE, []),
    "Kotlin": (CATEGORY_LANGUAGE, []),
    "Scala": (CATEGORY_LANGUAGE, []),
    "Ruby": (CATEGORY_LANGUAGE, []),
    "PHP": (CATEGORY_LANGUAGE, []),
    "Swift": (CATEGORY_LANGUAGE, []),
    "SQL": (CATEGORY_LANGUAGE, []),
    "Spring": (CATEGORY_FRAMEWORK, ["Spring Boot", "Spring Framework"]),
    "Django": (CATEGORY_FRAMEWORK, []),
    "Flask": (CATEGORY_FRAMEWORK, []),
    "FastAPI": (CATEGORY_FRAMEWORK, []),
    "React": (CATEGORY_FRAMEWORK, ["ReactJS", "React.js"]),
    "Angular": (CATEGORY_FRAMEWORK, ["AngularJS"]),
    "Vue": (CATEGORY_FRAMEWORK, ["Vue.js", "VueJS"]),
    "Next.js": (CATEGORY_FRAMEWORK, ["NextJS"]),
    "Node.js": (CATEGORY_FRAMEWORK, ["NodeJS", "Node"]),
    "Express": (CATEGORY_FRAMEWORK, ["Express.js", "ExpressJS"]),
    ".NET": (CATEGORY_FRAMEWORK, ["dotnet", "ASP.NET"]),
    "Rails": (CATEGORY_FRAMEWORK, ["Ruby on Rails"]),
    "gRPC": (CATEGORY_FRAMEWORK, []),
    "GraphQL": (CATEGORY_FRAMEWORK, []),
    "REST": (CATEGORY_PRACTICE, ["RESTful", "REST API", "REST APIs"]),
    "PostgreSQL": (CATEGORY_DATABASE, ["Postgres"]),
    "MySQL": (CATEGORY_DATABASE, []),
    "MongoDB": (CATEGORY_DATABASE, ["Mongo"]),
    "Redis": (CATEGORY_DATABASE, []),
    "Cassandra": (CATEGORY_DATABASE, []),
    "DynamoDB": (CATEGORY_DATABASE, []),
    "Elasticsearch": (CATEGORY_DATABASE, ["ElasticSearch", "ES"]),
    "SQLite": (CATEGORY_DATABASE, []),
    "Oracle Database": (CATEGORY_DATABASE, ["Oracle DB"]),
    "Snowflake": (CATEGORY_DATABASE, []),
    "BigQuery": (CATEGORY_DATABASE, []),
    "AWS": (CATEGORY_CLOUD, ["Amazon Web Services"]),
    "GCP": (CATEGORY_CLOUD, ["Google Cloud", "Google Cloud Platform"]),
    "Azure": (CATEGORY_CLOUD, ["Microsoft Azure"]),
    "S3": (CATEGORY_CLOUD, ["Amazon S3"]),
    "EC2": (CATEGORY_CLOUD, []),
    "Lambda": (CATEGORY_CLOUD, ["AWS Lambda"]),
    "Docker": (CATEGORY_TOOL, []),
    "Kubernetes": (CATEGORY_TOOL, ["k8s"]),
    "Terraform": (CATEGORY_TOOL, []),
    "Ansible": (CATEGORY_TOOL, []),
    "Jenkins": (CATEGORY_TOOL, []),
    "GitHub Actions": (CATEGORY_TOOL, []),
    "GitLab CI": (CATEGORY_TOOL, []),
    "CircleCI": (CATEGORY_TOOL, []),
    "Git": (CATEGORY_TOOL, []),
    "Kafka": (CATEGORY_TOOL, ["Apache Kafka"]),
    "RabbitMQ": (CATEGORY_TOOL, []),
    "Airflow": (CATEGORY_TOOL, ["Apache Airflow"]),
    "Spark": (CATEGORY_TOOL, ["Apache Spark", "PySpark"]),
    "Hadoop": (CATEGORY_TOOL, []),
    "Prometheus": (CATEGORY_TOOL, []),
    "Grafana": (CATEGORY_TOOL, []),
    "Datadog": (CATEGORY_TOOL, []),
    "Splunk": (CATEGORY_TOOL, []),
    "Jira": (CATEGORY_TOOL, []),
    "Linux": (CATEGORY_TOOL, []),
    "Nginx": (CATEGORY_TOOL, []),
    "Selenium": (CATEGORY_TOOL, []),
    "Playwright": (CATEGORY_TOOL, []),
    "pytest": (CATEGORY_TOOL, []),
    "JUnit": (CATEGORY_TOOL, []),
    "TensorFlow": (CATEGORY_TOOL, []),
    "PyTorch": (CATEGORY_TOOL, []),
    "scikit-learn": (CATEGORY_TOOL, ["sklearn"]),
    "pandas": (CATEGORY_TOOL, []),
    "NumPy": (CATEGORY_TOOL, []),
    "Microservices": (CATEGORY_PRACTICE, []),
    "Distributed Systems": (CATEGORY_PRACTICE, []),
    "CI/CD": (CATEGORY_PRACTICE, ["Continuous Integration", "Continuous Deployment"]),
    "Agile": (CATEGORY_PRACTICE, ["Scrum"]),
    "TDD": (CATEGORY_PRACTICE, ["Test Driven Development", "Test-Driven Development"]),
    "System Design": (CATEGORY_PRACTICE, []),
    "Data Structures": (CATEGORY_PRACTICE, []),
    "Algorithms": (CATEGORY_PRACTICE, []),
    "Machine Learning": (CATEGORY_PRACTICE, ["ML"]),
    "Deep Learning": (CATEGORY_PRACTICE, []),
    "Natural Language Processing": (CATEGORY_PRACTICE, ["NLP"]),
    "Computer Vision": (CATEGORY_PRACTICE, []),
    "Event-Driven Architecture": (CATEGORY_PRACTICE, ["Event Driven Architecture"]),
    "OAuth": (CATEGORY_PRACTICE, ["OAuth2", "OAuth 2.0"]),
    "Webpack": (CATEGORY_TOOL, []),
    "Vite": (CATEGORY_TOOL, []),
    "Tailwind CSS": (CATEGORY_FRAMEWORK, ["TailwindCSS", "Tailwind"]),
    "HTML": (CATEGORY_LANGUAGE, ["HTML5"]),
    "CSS": (CATEGORY_LANGUAGE, ["CSS3"]),
    "German": (CATEGORY_SPOKEN_LANGUAGE, ["Deutsch", "German-speaking", "German language"]),
    "French": (CATEGORY_SPOKEN_LANGUAGE, ["Français"]),
    "Spanish": (CATEGORY_SPOKEN_LANGUAGE, ["Español"]),
    "Italian": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Dutch": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Portuguese": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Mandarin": (CATEGORY_SPOKEN_LANGUAGE, ["Chinese", "Mandarin Chinese"]),
    "Japanese": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Korean": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Arabic": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Hindi": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Russian": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Polish": (CATEGORY_SPOKEN_LANGUAGE, []),
    "Swedish": (CATEGORY_SPOKEN_LANGUAGE, []),
}
