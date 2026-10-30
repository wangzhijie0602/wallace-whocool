package com.wallace.whocool.service;

import java.time.LocalDate;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.SalesModels;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 销售仅实时查询；不保存原始响应或派生报表。 */
@Service
public class SalesService {
    private final ManyibaoAccountMapper accounts;
    private final ManyibaoPasswordCipher cipher;
    private final ManyibaoClient client;
    public SalesService(ManyibaoAccountMapper accounts, ManyibaoPasswordCipher cipher, ManyibaoClient client) {
        this.accounts=accounts; this.cipher=cipher; this.client=client;
    }
    public SalesModels.Report query(long owner, long accountId, LocalDate start, LocalDate end) {
        if (start==null || end==null || start.getYear()<2000 || end.getYear()>2099 || start.isAfter(end))
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_SALES_RANGE","请选择有效的日期范围，开始日期不能晚于结束日期");
        var account=accounts.find(owner,accountId);
        if(account==null) throw new ApiException(HttpStatus.NOT_FOUND,"MANYIBAO_ACCOUNT_NOT_FOUND","满意堡账号不存在");
        var report=client.sales(account,cipher.decrypt(owner,account.username(),account.passwordCiphertext()),start,end);
        DemandService.unchanged(account,accounts.find(owner,accountId));
        return report;
    }
}
