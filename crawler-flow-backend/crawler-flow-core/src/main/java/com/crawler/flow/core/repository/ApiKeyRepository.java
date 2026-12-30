package com.crawler.flow.core.repository;
import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.crawler.flow.core.model.ApiKey;
import org.springframework.data.jpa.repository.JpaRepository;
public interface ApiKeyRepository extends JpaRepository<ApiKey, String> {
	Optional<ApiKey> findByKeyHash(String keyHash);
    @Query(value="select k.* from sp_api_key k left join sp_api_key_owner o on o.api_key_id=k.id "
        + "where coalesce(o.tenant_id,'default')=:tenant order by k.create_date desc,k.id",nativeQuery=true)
    List<ApiKey> findAllInTenant(@Param("tenant") String tenant);
}
