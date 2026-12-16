# 向量检索与租户过滤

[返回示例目录](../README.md) · [启动类](src/main/java/io/ddd4j/ai/samples/vectordb/VectorDbApplication.java) · [项目依赖](pom.xml)

使用 JDK 21，在 `ddd4j-ai` 仓库根目录执行。默认连接 `http://localhost:11434`，可用 `OLLAMA_BASE_URL` 指定服务。请先准备 `all-minilm`。

```sh
./mvnw -pl :ddd4j-ai-sample-vectordb -am package
jar=ddd4j-ai-samples/ddd4j-ai-sample-vectordb/target/ddd4j-ai-sample-vectordb.jar
java -jar "$jar" "仓库发货时效"
```

在带随机后缀的 east 和独立的 north 租户中各写入一条记录。检索前者只应显示杭州仓，删除后命中数应为 0。

`SimpleVectorStore` 保存在内存中。`VectorDbSample.searchWithTenant` 通过元数据 `tenantId` 构造过滤表达式。实际业务应从已验证的用户上下文获得租户标识，并对所有读写路径执行权限控制。

## 选择外部存储

本地学习用默认 `simple`。切换后端时仅打包一个 Starter，然后指定同名运行配置。后端名须与实际加载的 VectorStore 匹配，错误配置应失败。各后端的服务、索引、字段类型、连接信息与维度需单独准备。凭据通过受保护的运行配置注入。`initialize-schema` 默认关闭，部分后端在首次访问时可能自行检查或创建资源，请对外部环境使用只读账号。

| 后端名 | 适用条件或前提 |
| --- | --- |
| `pgvector` | PostgreSQL 已启用 vector 扩展，按业务维度准备向量列和元数据。 |
| `redis` | Redis Stack 已有搜索模块，tenantId 需要可过滤标签索引。 |
| `milvus`、`qdrant` | 独立语义检索服务，事先核对集合、向量长度和过滤字段。 |
| `elasticsearch`、`opensearch` | 同时使用全文和向量检索时校验索引映射。 |
| `chroma`、`mongodb-atlas`、`neo4j` | 分别适用于原型、文档搜索和图数据，需准备相应的集合或索引。 |
| `cassandra`、`couchbase`、`mariadb`、`oracle` | 在现有数据库上复用向量能力，需要支持向量的版本、驱动和表结构。 |
| `pinecone`、`weaviate`、`gemfire`、`typesense` | 根据已有托管索引或搜索服务选用，先验证元数据过滤语义和计费方式。 |

```sh
./mvnw -pl :ddd4j-ai-sample-vectordb -am -Pvector-pgvector -DskipTests=false package
VECTOR_BACKEND=pgvector VECTOR_TENANT=training java -jar "$jar" "仓库发货时效"
```

只读路径执行 Top 2 检索，输出后端、命中数、查询耗时、分数及原文，返回结果中有其他租户时直接拒绝。`VECTOR_TENANT` 是本机演示参数，生产环境须从可信身份派生。PGVector 与 Redis 默认 `VECTOR_DIMENSIONS=384`，与 all-minilm 对齐。切换嵌入模型时同步检查维度并在隔离环境重建索引。不同后端的得分定义、首轮延迟和模型预热不同，不应直接做排名。

## 可重复的容器验证

准备本机 Docker、Ollama 和 all-minilm。先保存前一步生成的 PGVector JAR，再打包 Redis。`verify_vectors.py` 在随机本机端口启动独立容器，仅在容器中开启建表及 `VECTOR_FIXTURE=isolated`。按 ID 删除两条自制记录并复查，结束时移除自己创建的容器。禁止在业务环境启用写入开关。

```sh
artifacts=$(mktemp -d)
cp "$jar" "$artifacts/pgvector.jar"
./mvnw -pl :ddd4j-ai-sample-vectordb -am -Pvector-redis -DskipTests=false package
cp "$jar" "$artifacts/redis.jar"
OLLAMA_BASE_URL=http://127.0.0.1:11434 python3 scripts/verify_vectors.py \
  --pgvector "$artifacts/pgvector.jar" --redis "$artifacts/redis.jar"
```

其余配置可通过 `-Pvector-后端名` 单独打包。打包成功只覆盖依赖解析与编译，服务连接、权限、维度及租户过滤仍需在对应服务上验收。

## 用 PostgresML 在数据库侧生成查询向量

PostgresML 是嵌入模型选项，PGVector 仍负责存储和过滤。在已启用 pgml 与 vector 的专用只读环境中使用。模型应已在数据库侧准备好，转换器、元数据策略、维度必须与索引构建时一致。不要向没有授权的服务发送查询内容。

```sh
./mvnw -pl :ddd4j-ai-sample-vectordb -am -Pvector-pgvector,embedding-postgresml -DskipTests=false package
export VECTOR_BACKEND=pgvector,postgresml VECTOR_TENANT=training
export POSTGRESML_TRANSFORMER=sentence-transformers/all-MiniLM-L6-v2 VECTOR_DIMENSIONS=384
java -jar "$jar" "仓库发货时效"
```

连接地址与只读凭据通过 Spring 数据源配置注入。`application-postgresml.properties` 选择数据库侧 EmbeddingModel，关闭创建扩展和初始化向量表，连接池使用只读模式。不要设置 `VECTOR_FIXTURE`。不要将其他模型生成的向量和此模型的向量混用，即使二者维度相同。

可以用 `python3 scripts/verify_vectors.py --postgresml-missing "$jar"` 在仅有 PGVector 的一次性容器上验证缺少 pgml 时请求明确失败。该检查只证明调用路径和失败行为，正常推理质量需要在已部署模型的环境中检验。
