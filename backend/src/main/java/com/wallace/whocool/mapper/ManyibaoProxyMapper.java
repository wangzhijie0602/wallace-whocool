package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.ManyibaoProxyBinding;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ManyibaoProxyMapper {
    record Region(String provinceCode, String cityCode) { }

    @Select("SELECT province_code,city_code FROM manyibao_accounts WHERE id=#{account}")
    Region region(@Param("account") long account);

    @Select("SELECT proxy_host AS host, proxy_port AS port, auth_ciphertext, provider_key FROM manyibao_account_proxies WHERE account_id=#{account}")
    ManyibaoProxyBinding find(@Param("account") long account);

    /** 账号主键冲突时保留先写入的代理。调用方必须回查实际绑定，不能依赖驱动的影响行数。 */
    @Insert(databaseId = "mysql", value = """
        INSERT INTO manyibao_account_proxies(account_id,proxy_host,proxy_port,auth_ciphertext,provider_key)
        VALUES(#{account},#{binding.host},#{binding.port},#{binding.authCiphertext},#{binding.providerKey})
        ON DUPLICATE KEY UPDATE account_id=account_id
        """)
    @Insert("""
        INSERT INTO manyibao_account_proxies(account_id,proxy_host,proxy_port,auth_ciphertext,provider_key)
        VALUES(#{account},#{binding.host},#{binding.port},#{binding.authCiphertext},#{binding.providerKey})
        ON CONFLICT(account_id) DO NOTHING
        """)
    int bindIfAbsent(@Param("account") long account, @Param("binding") ManyibaoProxyBinding binding);

    @Delete("""
        DELETE FROM manyibao_account_proxies
        WHERE account_id=#{account} AND proxy_host=#{binding.host} AND proxy_port=#{binding.port}
          AND auth_ciphertext=#{binding.authCiphertext} AND provider_key=#{binding.providerKey}
        """)
    int removeFailed(@Param("account") long account, @Param("binding") ManyibaoProxyBinding binding);
}
