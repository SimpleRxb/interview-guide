package interview.guide.modules.llmprovider.model;

public record EmbeddingConfig(String model, Integer dimensions) implements KindConfig {

  /** 与 V1__init_schema.sql 的 public.vector(1024) 及 spring.ai.vectorstore.pgvector.dimensions 对齐。 */
  public static final int VECTOR_STORE_DIMENSIONS = 1024;
}
