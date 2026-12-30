package org.crawler.flow.core.service;

import java.util.List;

import org.crawler.flow.core.model.DataSource;
import org.crawler.flow.core.repository.DataSourceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class DataSourceService {

	@Autowired
	private DataSourceRepository repository;
	@Autowired
	private DataSourceUsageService usage;
    @Autowired private DataSourceGovernanceService governance;
    public void require(String tenant,String id){governance.require(tenant,id);}
    public void requireFlowSources(String tenant,String xml){
        if(xml==null||xml.isBlank())return;
        try{
            var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);factory.setFeature("http://xml.org/sax/features/external-general-entities",false);factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
            var doc=factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new java.io.StringReader(xml)));
            var properties=doc.getElementsByTagName("JsonProperty");
            for(int i=0;i<properties.getLength();i++){
                var object=com.alibaba.fastjson2.JSON.parseObject(properties.item(i).getTextContent());
                String source=object==null?null:object.getString("datasourceId");
                if(source!=null&&!source.isBlank())governance.require(tenant,source);
            }
        }catch(IllegalArgumentException denied){throw denied;}
        catch(Exception invalid){throw new IllegalArgumentException("流程配置无法验证数据源归属");}
    }
    public void own(String tenant,String id){governance.own(tenant,id);}
    public Page<DataSource> scoped(String tenant,Pageable pageable){
        java.util.List<String> ids=governance.ids(tenant);
        var all=new java.util.ArrayList<DataSource>();repository.findAllById(ids).forEach(all::add);
        all.sort(java.util.Comparator.comparing(DataSource::getCreateDate,java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
        int start=(int)Math.min(all.size(),pageable.getOffset()),end=Math.min(all.size(),start+pageable.getPageSize());
        return new org.springframework.data.domain.PageImpl<>(all.subList(start,end),pageable,all.size());
    }
    public List<DataSource> scopedAll(String tenant){
        return repository.findAllById(governance.ids(tenant));
    }
    public static DataSource masked(DataSource source){
        var item=new DataSource();item.setId(source.getId());item.setName(source.getName());item.setDriverClassName(source.getDriverClassName());
        item.setJdbcUrl(source.getJdbcUrl());item.setUsername(source.getUsername());item.setCreateDate(source.getCreateDate());return item;
    }

	public Page<DataSource> findAll(Pageable pageable){
		return repository.findAll(pageable);
	}

	public long count(String tenant){return governance.ids(tenant).size();}

	public long count(){
		return repository.count();
	}

	public List<DataSource> selectAll(){
		return repository.selectAll();
	}

	public DataSource get(String id){
		return repository.getReferenceById(id);
	}

	public DataSource save(DataSource datasource){
		return repository.saveAndFlush(datasource);
	}

	@org.springframework.transaction.annotation.Transactional
	public void remove(String id){
		usage.assertUnused(id);
		repository.deleteById(id);
        governance.forget(id);
	}
}
