/**
 * IDP 服务层。状态机为核心：全部写操作走服务层校验并留痕（同事务写 log），
 * 事务边界见 02 文档 §3.2/§3.4。子包 impl 放实现，dto/vo 放出入参。
 */
package com.company.ability.idp.service;
