
package com.faf.jiggly.pocket.adapter.in.http; // Your web adapter package

import com.faf.jiggly.pocket.domain.usecase.AdminService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;




@RestController
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService adminService;
    

    public AdminController(AdminService adminService){
        this.adminService=adminService;
    }
    

    @GetMapping("/stats")
    public AdminService.Stats stats(){
        return adminService.stats();
    }


}
